package com.gentv.tv;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserManager;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;
import static org.robolectric.util.ReflectionHelpers.setStaticField;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class HomeSettingsInPlaceTest {
    @Test public void lockedHomeForwardsKeysWithoutCreatingObserverOrOpeningMotionPreferences() {
        Application app = RuntimeEnvironment.getApplication();
        UserManager users = (UserManager) app.getSystemService(Context.USER_SERVICE);
        shadowOf(users).setUserUnlocked(false);
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = controller.get();
            assertTrue(home.waitingForUnlock());
            setStaticField(MotionPreferences.class, "instance", null);
            final KeyEvent[] received = new KeyEvent[1];
            android.app.Dialog delegate = new android.app.Dialog(home) {
                @Override public boolean dispatchKeyEvent(KeyEvent event) {
                    received[0] = event;
                    return event.getAction() == KeyEvent.ACTION_DOWN;
                }
            };
            FocusBoundaryWindowCallback callback = new FocusBoundaryWindowCallback(delegate, home.getWindow(), home);
            KeyEvent down = new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT);
            assertTrue(callback.dispatchKeyEvent(down));
            assertSame(down, received[0]);
            assertFalse(callback.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT)));
            assertNull(getField(callback, "observer"));
            assertNull(ReflectionHelpers.getStaticField(MotionPreferences.class, "instance"));
            shadowOf(users).setUserUnlocked(true);
            assertTrue(callback.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)));
            assertNotNull(getField(callback, "observer"));
            assertNull(ReflectionHelpers.getStaticField(MotionPreferences.class, "instance"));
        } finally {
            shadowOf(users).setUserUnlocked(true);
        }
    }

    @Test public void newerThemeTriggersRebuildBeforeStaleHomeCanResetNewChoices() throws Exception {
        File folder = Files.createTempDirectory("home-theme").toFile();
        File copy = new File(folder, "copy.json");
        File token = new File(folder, "theme_revision");
        Files.write(token.toPath(), "first".getBytes(StandardCharsets.US_ASCII));
        ThemeSnapshot first = ThemeSnapshot.load(copy, folder);
        setStaticField(com.gentv.tv.Config.class, "theme", first);
        setStaticField(com.gentv.tv.Config.class, "nextThemeCheck", Long.MAX_VALUE);
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).create()) {
            MainActivity home = controller.get();
            SharedPreferences prefs = home.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Context.MODE_PRIVATE);
            Files.write(token.toPath(), "second".getBytes(StandardCharsets.US_ASCII));
            ThemeSnapshot second = ThemeSnapshot.load(copy, folder);
            setStaticField(com.gentv.tv.Config.class, "theme", second);
            com.gentv.tv.Config.syncThemeChoices(prefs, second);
            prefs.edit().putInt("columns", 7).putBoolean("animations", false)
                    .putLong(com.gentv.tv.Config.SETTINGS_REVISION_KEY, 1234L).apply();
            ReflectionHelpers.callInstanceMethod(home, "refreshHomeSettings");
            assertTrue((Boolean) getField(home, "homeRebuildPending"));
            assertSame(first, getField(home, "builtTheme"));
            assertEquals(second.signature, prefs.getString("theme_signature", null));
            assertEquals(7, prefs.getInt("columns", 0));
            assertFalse(prefs.getBoolean("animations", true));
        } finally {
            setStaticField(com.gentv.tv.Config.class, "theme", null);
            setStaticField(com.gentv.tv.Config.class, "nextThemeCheck", 0L);
            Files.deleteIfExists(token.toPath());
            Files.deleteIfExists(folder.toPath());
        }
    }

    @Test public void disablingMotionSettlesAnInFlightPanelAndCrossfadeImmediately() {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = controller.get();
            HomeContentController extensions = getField(home, "homeContent");
            extensions.setAnimationsEnabled(true);
            FrameLayout content = getField(extensions, "content");
            FrameLayout art = getField(extensions, "backgrounds");
            View pane = new View(home), old = new View(home);
            content.addView(old);
            content.addView(pane);
            setField(extensions, "pane", pane);
            setField(extensions, "outgoing", old);
            pane.setTranslationY(15f);
            pane.setAlpha(.2f);
            pane.animate().translationY(0).alpha(1).setDuration(280).start();
            ImageView next = new ImageView(home);
            art.addView(new ImageView(home));
            art.addView(next);
            setField(extensions, "backgroundKey", "current");
            next.setAlpha(.35f);
            next.animate().alpha(1).setDuration(700).start();
            extensions.setAnimationsEnabled(false);
            assertNull(old.getParent());
            assertEquals(0f, pane.getTranslationY(), 0f);
            assertEquals(1f, pane.getAlpha(), 0f);
            assertEquals(1, art.getChildCount());
            assertSame(next, art.getChildAt(0));
            assertEquals(1f, next.getAlpha(), 0f);
            ReflectionHelpers.callInstanceMethod(extensions, "fadeBackground");
            assertEquals(0, art.getChildCount());
        }
    }

    @Test public void changingGridAndWallpaperRetainsHomeViewsAndAdapter() {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = controller.get();
            View root = home.findViewById(R.id.root);
            RecyclerView grid = home.findViewById(R.id.grid);
            RecyclerView.Adapter<?> adapter = grid.getAdapter();
            HomeContentController extensions = getField(home, "homeContent");
            GridLayoutManager manager = (GridLayoutManager) grid.getLayoutManager();
            SharedPreferences prefs = home.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Context.MODE_PRIVATE);

            controller.pause().stop();
            prefs.edit().putInt(com.gentv.tv.Config.COLUMNS_KEY, 7)
                    .putInt(TileStyle.SPACING_KEY, TileStyle.MIN_SPACING)
                    .putInt(TileStyle.CORNER_KEY, 8)
                    .putBoolean("animations", false)
                    .putInt(com.gentv.tv.Config.DOCK_OPACITY_KEY, 70).apply();
            BundledWallpapers.select(home, "classic");
            controller.restart().start().resume();

            assertSame(root, home.findViewById(R.id.root));
            assertSame(grid, home.findViewById(R.id.grid));
            assertSame(adapter, grid.getAdapter());
            assertSame(extensions, getField(home, "homeContent"));
            assertFalse((Boolean) getField(extensions, "animations"));
            assertSame(manager, grid.getLayoutManager());
            assertEquals(7, manager.getSpanCount());
            assertEquals(TileStyle.MIN_SPACING, TileStyle.spacing());
            controller.pause().stop();
            prefs.edit().putBoolean("animations", true).putLong(com.gentv.tv.Config.SETTINGS_REVISION_KEY,
                    prefs.getLong(com.gentv.tv.Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
            controller.restart().start().resume();
            assertTrue((Boolean) getField(extensions, "animations"));
        }
    }
}
