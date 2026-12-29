package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.getStaticField;
import static org.robolectric.util.ReflectionHelpers.setField;
import static org.robolectric.util.ReflectionHelpers.setStaticField;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class,
        shadows = {FullscreenDialogTest.WindowCopy.class, FullscreenDialogTest.WindowBlur.class})
public class FullscreenDialogTest {
    private ActivityController<Activity> host;
    private Activity activity;

    @Before public void setUp() {
        WindowCopy.requests = 0;
        WindowBlur.enabled = false;
        WindowBlur.listener = null;
        host = Robolectric.buildActivity(Activity.class).setup();
        activity = host.get();
        layoutHost(activity);
    }

    @After public void tearDown() {
        DialogBackdrop.dismissFullscreen(activity);
        if (WindowCopy.callback != null) WindowCopy.finish(PixelCopy.ERROR_SOURCE_NO_DATA);
        host.close();
    }

    @Test public void folderToManageCanDrawImmediatelyWithTheSameRecentFrame() throws Exception {
        TvDialog grid = (TvDialog) FolderSheet.grid(activity, "Folder", null, Collections.emptyList(),
                index -> { }, null, null, null, null, 0, 0);
        Opening folder = new Opening(grid, getField(grid, "fullscreen"));
        assertFalse(folder.drawDeferred());
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        DialogBackdrop.Frame first = folder.frame();
        assertNotNull(first);
        assertFalse(folder.drawDeferred());
        folder.dialog.dismiss();

        TvDialog menu = (TvDialog) FolderSheet.list(activity, "Manage", null, Collections.emptyList(), index -> { });
        Opening manage = new Opening(menu, getField(menu, "fullscreen"));
        assertEquals(1, WindowCopy.requests);
        assertSame(first, manage.frame());
        assertFalse(manage.drawDeferred());

        manage.dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        assertFalse(open(activity).drawDeferred());
        assertEquals(2, WindowCopy.requests);
    }

    @Test public void android9DrawsScrimImmediatelyThenAppliesAndCachesALateFrame() throws Exception {
        int sdk = Build.VERSION.SDK_INT;
        setStaticField(Build.VERSION.class, "SDK_INT", 28);
        try {
            Opening dialog = open(activity);
            assertTrue(dialog.dialog.isShowing());
            assertFalse(dialog.drawDeferred());
            assertNull(dialog.frame());
            assertEquals(FullscreenBackdrop.SCRIM, dialog.drawScrim());
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);

            Bitmap late = WindowCopy.bitmap;
            WindowCopy.finish(PixelCopy.SUCCESS);
            drainFilter();
            DialogBackdrop.Frame frame = dialog.frame();
            assertNotNull(frame);
            assertSame(late, frame.bitmap);
            assertFalse(late.isRecycled());
            assertNotNull(getField(dialog.layer, "fade"));

            dialog.dialog.dismiss();
            Opening next = open(activity);
            assertEquals(1, WindowCopy.requests);
            assertSame(frame, next.frame());
            assertNull(getField(next.layer, "fade"));
        } finally {
            setStaticField(Build.VERSION.class, "SDK_INT", sdk);
        }
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void android9AppMenuRecapturesAfterHostMovesAndDrawsBlur() throws Exception {
        Opening menu = openAppMenu();
        assertTrue(menu.dialog.isShowing());
        assertFalse(menu.drawDeferred());
        assertNull(menu.frame());
        assertEquals(0x90, Color.alpha(menu.drawBackgroundPixel()));
        assertSame(activity.getWindow(), WindowCopy.source);

        // The host can get a new screen origin when the fullscreen dialog attaches.
        activity.getWindow().getDecorView().offsetTopAndBottom(8);
        WindowCopy.finish(PixelCopy.SUCCESS);
        shadowOf(Looper.getMainLooper()).idleFor(32, TimeUnit.MILLISECONDS);
        assertEquals(2, WindowCopy.requests);
        assertSame(activity.getWindow(), WindowCopy.source);

        paintHardEdge(WindowCopy.bitmap);
        WindowCopy.finish(PixelCopy.SUCCESS);
        assertDrawsBlur(menu);
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void android9AppMenuRecoversFromAnEmptySuccessfulCopy() throws Exception {
        Opening menu = openAppMenu();
        assertFalse(menu.drawDeferred());
        assertEquals(0x90, Color.alpha(menu.drawBackgroundPixel()));
        WindowCopy.bitmap.eraseColor(Color.TRANSPARENT);
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        assertDrawsBlur(menu);
        assertTrue(menu.frame().software);
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void android9AppMenuBlursLowMemoryHomeWithStandardMotionAndASurfaceView() throws Exception {
        ActivityManager memory = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        info.totalMem = 1536L * 1024 * 1024;
        shadowOf(memory).setMemoryInfo(info);
        shadowOf(memory).setMemoryClass(128);
        activity.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean("animations", true).putBoolean("advanced_effects", false).apply();
        assertTrue(DesktopStore.limitedDevice(activity));
        assertTrue(MotionPreferences.get(activity).animations());
        assertTrue(MotionPreferences.get(activity).reducedMotion());
        assertFalse(com.gentv.tv.Config.load(activity).advancedEffects);

        Opening menu = openAppMenu(new SurfaceView(activity));
        assertEquals(0x90, Color.alpha(menu.drawBackgroundPixel()));
        assertSame("SurfaceView must not prevent a copy of the Home window", activity.getWindow(), WindowCopy.source);
        paintHardEdge(WindowCopy.bitmap);
        WindowCopy.finish(PixelCopy.SUCCESS);
        assertDrawsBlur(menu);
        assertFalse(menu.frame().software);
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void android9CapturesAfterTheFirstDrawWhenTheHostIsNotLaidOutYet() throws Exception {
        activity.getWindow().getDecorView().layout(0, 0, 0, 0);
        Opening dialog = open(activity);
        assertNull(dialog.frame());
        assertEquals(0, WindowCopy.requests);

        layoutHost(activity);
        layoutFullscreen(dialog.layer);
        dialog.drawScrim();
        shadowOf(Looper.getMainLooper()).idle();
        assertSame(activity.getWindow(), WindowCopy.source);
        paintHardEdge(WindowCopy.bitmap);
        WindowCopy.finish(PixelCopy.SUCCESS);
        assertDrawsBlur(dialog);
    }

    @Test public void overlappingDialogsShareACaptureEvenWhenTheFirstCloses() throws Exception {
        Opening first = open(activity);
        Opening second = open(activity);
        assertEquals(1, WindowCopy.requests);
        first.dialog.dismiss();
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        assertNull(first.frame());
        assertNotNull(second.frame());
        assertFalse(second.frame().bitmap.isRecycled());
    }

    @Test public void dismissDiscardsTheFrameQueuedByTheFilter() throws Exception {
        Opening dialog = open(activity);
        Bitmap late = WindowCopy.bitmap;
        WindowCopy.finish(PixelCopy.SUCCESS);
        awaitFilterWorker();
        dialog.dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(late.isRecycled());
        assertNull(dialog.frame());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void failedPixelCopySkipsCanvasWhileTheVideoTextureIsVisible() throws Exception {
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(Color.BLACK);
        TextureView video = new TextureView(activity);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1));
        activity.setContentView(root);
        layoutHost(activity);

        Opening live = open(activity);
        Bitmap omittedVideo = WindowCopy.bitmap;
        WindowCopy.finish(PixelCopy.ERROR_SOURCE_NO_DATA);
        assertTrue(omittedVideo.isRecycled());
        assertNull(live.frame());
        assertFalse(live.drawDeferred());
        live.dialog.dismiss();

        video.setVisibility(View.GONE);
        Opening still = open(activity);
        WindowCopy.finish(PixelCopy.ERROR_SOURCE_NO_DATA);
        drainFilter();
        assertNotNull(still.frame());
        assertTrue(still.frame().software);

        still.dialog.dismiss();
        video.setVisibility(View.VISIBLE);
        Opening resumed = open(activity);
        assertEquals(3, WindowCopy.requests);
        assertNull(resumed.frame());
    }

    @Test public void hostCleanupDismissesTheDialogAndInvalidatesThePendingCapture() {
        Opening pending = open(activity);
        Bitmap late = WindowCopy.bitmap;
        DialogBackdrop.dismissFullscreen(activity);
        assertFalse(pending.dialog.isShowing());
        WindowCopy.finish(PixelCopy.SUCCESS);
        assertTrue(late.isRecycled());
        assertNull(pending.frame());

        assertFalse(open(activity).drawDeferred());
        assertEquals(2, WindowCopy.requests);
    }

    @Test public void hostCleanupDropsThePreviouslyReusableFrame() throws Exception {
        Opening first = open(activity);
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        assertNotNull(first.frame());
        DialogBackdrop.dismissFullscreen(activity);
        assertNull(first.frame());

        assertFalse(open(activity).drawDeferred());
        assertEquals(2, WindowCopy.requests);
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void compactDialogsCaptureControlCenterOverHomeAndReleaseOnClose() throws Exception {
        FrameLayout home = new FrameLayout(activity);
        home.addView(new SurfaceView(activity), new FrameLayout.LayoutParams(32, 32));
        activity.setContentView(home);
        layoutHost(activity);
        try (ActivityController<QuickSettingsActivity> control = openControlCenter()) {
            QuickSettingsActivity center = control.get();
            setField(center, "desktopWindow", new WeakReference<>(activity.getWindow()));
            for (String entry : new String[]{"desktopGuard", "keyMapping"}) {
                Opening dialog = openCompact(center, entry);
                assertFalse(dialog.drawDeferred());
                assertSame(center.getWindow(), WindowCopy.source);
                Bitmap panel = WindowCopy.bitmap;
                assertEquals(160, panel.getWidth());
                assertEquals(90, panel.getHeight());
                panel.eraseColor(0x80FF0000);
                WindowCopy.finish(PixelCopy.SUCCESS);
                assertSame(activity.getWindow(), WindowCopy.source);
                WindowCopy.bitmap.eraseColor(Color.BLUE);
                WindowCopy.finish(PixelCopy.SUCCESS);
                drainFilter();
                assertTrue(panel.isRecycled());
                assertNotNull(dialog.frame());
                assertEquals(0xFF80007F, dialog.frame().bitmap.getPixel(80, 45));

                dialog.dialog.cancel();
                shadowOf(Looper.getMainLooper()).idle();
                assertFalse(dialog.dialog.isShowing());
                assertNull(dialog.layer.getWindowToken());
                assertNull(dialog.frame());
                DialogBackdrop.dismissFullscreen(center);
            }
            assertEquals(4, WindowCopy.requests);
        }
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void compactDialogRedrawsBothWindowsWhenTheirCopiesAreTransparent() throws Exception {
        activity.getWindow().getDecorView().setBackgroundColor(Color.BLUE);
        try (ActivityController<QuickSettingsActivity> control = openControlCenter()) {
            QuickSettingsActivity center = control.get();
            setField(center, "desktopWindow", new WeakReference<>(activity.getWindow()));
            Opening dialog = openCompact(center, "keyMapping");
            assertSame(center.getWindow(), WindowCopy.source);
            WindowCopy.bitmap.eraseColor(Color.TRANSPARENT);
            WindowCopy.finish(PixelCopy.SUCCESS);
            assertSame(activity.getWindow(), WindowCopy.source);
            WindowCopy.bitmap.eraseColor(Color.TRANSPARENT);
            WindowCopy.finish(PixelCopy.SUCCESS);
            drainFilter();
            drainFilter();

            DialogBackdrop.Frame frame = dialog.frame();
            assertNotNull(frame);
            assertTrue(frame.software);
            assertTrue(frame.underlaySoftware);
            assertEquals(255, Color.alpha(frame.bitmap.getPixel(0, 0)));
            assertEquals(2, WindowCopy.requests);
        }
    }

    @Test public void controlCenterClearsCapturesOnPauseAndRecapturesAfterAPermissionPage() throws Exception {
        try (ActivityController<QuickSettingsActivity> control = openControlCenter()) {
            QuickSettingsActivity center = control.get();
            Opening dialog = openCompact(center, "desktopGuard");
            WindowCopy.finish(PixelCopy.SUCCESS);
            drainFilter();
            assertNotNull(dialog.frame());

            setField(center, "awaitingPage", true);
            control.pause();
            assertTrue(dialog.dialog.isShowing());
            assertNull(dialog.frame());
            assertTrue(dialog.layer.willNotDraw());
            control.resume();
            assertSame(center.getWindow(), WindowCopy.source);
            assertEquals(2, WindowCopy.requests);
            assertFalse(dialog.layer.willNotDraw());

            Bitmap late = WindowCopy.bitmap;
            control.pause().stop().destroy();
            assertFalse(dialog.dialog.isShowing());
            WindowCopy.finish(PixelCopy.SUCCESS);
            assertTrue(late.isRecycled());
            assertNull(dialog.frame());
        }
    }

    @Test public void destroyedHomeReleasesTheControlCenterSourceAndRejectsItsLateFrame() {
        try (ActivityController<Activity> home = Robolectric.buildActivity(Activity.class).setup();
             ActivityController<QuickSettingsActivity> control = openControlCenter()) {
            layoutHost(home.get());
            QuickSettingsActivity center = control.get();
            setField(center, "desktopWindow", new WeakReference<>(home.get().getWindow()));
            Opening dialog = openCompact(center, "keyMapping");
            WindowCopy.finish(PixelCopy.SUCCESS);
            assertSame(home.get().getWindow(), WindowCopy.source);
            Bitmap late = WindowCopy.bitmap;

            home.pause().stop().destroy();
            assertNull(center.desktopWindow());
            WindowCopy.finish(PixelCopy.SUCCESS);
            assertTrue(late.isRecycled());
            assertNull(dialog.frame());
        }
    }

    @Test public void controlCenterKeepsTheLiveDesktopWhenVideoCannotBeCopied() {
        activity.setContentView(new TextureView(activity));
        layoutHost(activity);
        try (ActivityController<QuickSettingsActivity> control = openControlCenter()) {
            QuickSettingsActivity center = control.get();
            setField(center, "desktopWindow", new WeakReference<>(activity.getWindow()));
            Opening dialog = openCompact(center, "keyMapping");
            WindowCopy.finish(PixelCopy.SUCCESS);
            assertSame(activity.getWindow(), WindowCopy.source);
            Bitmap failed = WindowCopy.bitmap;
            WindowCopy.finish(PixelCopy.ERROR_SOURCE_NO_DATA);
            assertTrue(failed.isRecycled());
            assertFalse(dialog.drawDeferred());
            assertNull(dialog.frame());
        }
    }

    @Test public void aboutAndStartupPickerUseTheControlCenterCompositeAndCloseOnPause() throws Exception {
        try (ActivityController<QuickSettingsActivity> control = openControlCenter()) {
            QuickSettingsActivity center = control.get();
            setField(center, "desktopWindow", new WeakReference<>(activity.getWindow()));
            for (String action : new String[]{"showAbout", "showOpenOnStart"}) {
                callInstanceMethod(center, action);
                DialogSlot<?> slot = getField(center, "infoDialog");
                TvDialog dialog = getField(slot, "current");
                Opening opening = new Opening(dialog, getField(dialog, "fullscreen"));
                assertSame(center.getWindow(), WindowCopy.source);
                WindowCopy.finish(PixelCopy.SUCCESS);
                assertSame(activity.getWindow(), WindowCopy.source);
                WindowCopy.finish(PixelCopy.SUCCESS);
                drainFilter();
                assertNotNull(opening.frame());
                control.pause();
                assertFalse(dialog.isShowing());
                assertNull(opening.layer.getWindowToken());
                assertNull(opening.frame());
                DialogBackdrop.dismissFullscreen(center);
                control.resume();
            }
        }
    }

    @Test public void appLibraryPinsTheSettingsWindowAndCancelsTheCaptureOnPause() throws Exception {
        try (ActivityController<LauncherSettingsActivity> control = Robolectric.buildActivity(LauncherSettingsActivity.class).setup()) {
            LauncherSettingsActivity settings = control.get();
            layoutHost(settings);
            LauncherSettingRow removed = settings.findViewById(R.id.moreAppsChoice);
            TextView title = (TextView) removed.getChildAt(0);
            assertEquals(settings.getString(R.string.settings_removed_apps), title.getText().toString());
            int left = removed.getLeft() + title.getLeft();
            for (int id : new int[]{R.id.shapeChoice, R.id.cornerChoice, R.id.columnsChoice, R.id.spacingChoice,
                    R.id.dockChoice, R.id.animationsChoice, R.id.advancedChoice, R.id.systemFolderChoice,
                    R.id.updatePromptsChoice}) {
                LauncherSettingRow row = settings.findViewById(id);
                assertEquals(left, row.getLeft() + row.getChildAt(0).getLeft());
            }
            assertTrue(removed.performClick());
            java.util.concurrent.ExecutorService loader = getStaticField(AppLibraryDialog.class, "LOADER");
            loader.submit(() -> { }).get(5, TimeUnit.SECONDS);
            shadowOf(Looper.getMainLooper()).idle();
            AppLibraryDialog library = getField(settings, "removedAppsLibrary");
            assertNotNull(library);
            TvDialog dialog = getField(library, "dialog");
            assertTrue(dialog.isShowing());
            assertTrue(dialog.hasFullscreenBackdrop());
            assertSame(settings.getWindow(), WindowCopy.source);
            Bitmap pending = WindowCopy.bitmap;
            control.pause();
            assertFalse(dialog.isShowing());
            assertNull(getField(settings, "removedAppsLibrary"));
            WindowCopy.finish(PixelCopy.SUCCESS);
            assertTrue(pending.isRecycled());
        }
    }

    @Test @Config(sdk = {31, 32, 33, 34})
    public void nativeFullscreenBlurFollowsCompositorAvailabilityAndClearsOnClose() throws Exception {
        WindowBlur.enabled = true;
        Opening dialog = open(activity);
        assertEquals(0, WindowCopy.requests);
        assertFalse(dialog.drawDeferred());
        assertTrue(dialog.dialog.getWindow().getAttributes().getBlurBehindRadius() > 0);
        WindowBlur.change(false);
        assertEquals(0, dialog.dialog.getWindow().getAttributes().getBlurBehindRadius());
        assertSame(activity.getWindow(), WindowCopy.source);
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        assertNotNull(dialog.frame());
        WindowBlur.change(true);
        assertNull(dialog.frame());
        dialog.dialog.dismiss();
        assertEquals(0, dialog.dialog.getWindow().getAttributes().getBlurBehindRadius());
        assertTrue((dialog.dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_BLUR_BEHIND) == 0);
        assertNull(WindowBlur.listener);
    }

    @Test public void legacyAndSoftwarePathsKeepTheScrimWhenCaptureIsUnavailable() throws Exception {
        int sdk = Build.VERSION.SDK_INT;
        try {
            for (int legacy : new int[]{17, 20}) {
                setStaticField(Build.VERSION.class, "SDK_INT", legacy);
                Opening dialog = open(activity);
                assertFalse(dialog.drawDeferred());
                assertNull(dialog.frame());
                dialog.dialog.dismiss();
            }
            setStaticField(Build.VERSION.class, "SDK_INT", 23);
            Opening still = open(activity);
            still.drawScrim();
            shadowOf(Looper.getMainLooper()).idle();
            drainFilter();
            assertNotNull(still.frame());
            assertTrue(still.frame().software);
            DialogBackdrop.dismissFullscreen(activity);
            activity.setContentView(new TextureView(activity));
            layoutHost(activity);
            Opening video = open(activity);
            assertFalse(video.drawDeferred());
            assertNull(video.frame());
            video.dialog.dismiss();

            activity.setContentView(new View(activity) {
                @Override public void draw(Canvas canvas) { throw new OutOfMemoryError("software view"); }
            });
            layoutHost(activity);
            Opening failed = open(activity);
            assertNull(failed.frame());
            assertFalse(failed.drawDeferred());
            assertEquals(0, WindowCopy.requests);
        } finally {
            setStaticField(Build.VERSION.class, "SDK_INT", sdk);
        }
    }

    @Test public void defaultHomeShowsAReadyBannerAndTheGuardDividerSkipsFocus() throws Exception {
        ComponentName home = new ComponentName(activity, MainActivity.class);
        PackageManager packages = activity.getPackageManager();
        packages.setComponentEnabledSetting(home, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        assertFalse(HomeSettingsActivity.isDefaultHome(activity));
        DesktopGuardDialog dialog = new DesktopGuardDialog(activity, ignored -> false);
        CompactSettingsSheet sheet = getField(dialog, "sheet");
        CompactSettingsSheet.Status summary = getField(dialog, "summary");
        TextView message = getField(summary, "message");
        dialog.show();
        drainGuardStatus();
        assertFalse(activity.getString(R.string.watchdog_default_ready).contentEquals(message.getText()));

        packages.setComponentEnabledSetting(home, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
        assertTrue(HomeSettingsActivity.isDefaultHome(activity));
        dialog.onPageReturned();
        assertFalse(activity.getString(R.string.watchdog_default_ready).contentEquals(message.getText()));
        drainGuardStatus();
        assertEquals(activity.getString(R.string.watchdog_default_ready), message.getText().toString());
        assertEquals(CompactSettingsSheet.Tone.GREEN.ink, message.getCurrentTextColor());
        CompactSettingsSheet.Link homeRow = getField(dialog, "home");
        TextView value = getField(homeRow, "value");
        assertEquals(activity.getString(R.string.watchdog_default_set), value.getText().toString());
        assertEquals(CompactSettingsSheet.Tone.GREEN.ink, value.getCurrentTextColor());

        View toggle = getField(dialog, "toggle");
        LinearLayout heading = (LinearLayout) sheet.column.getChildAt(sheet.column.indexOfChild(homeRow.row) + 1);
        assertEquals(activity.getString(R.string.watchdog_fallback_section), ((TextView) heading.getChildAt(0)).getText());
        assertFalse(heading.isFocusable());
        assertFalse(heading.getChildAt(1).isFocusable());
        assertTrue(heading.getFocusables(View.FOCUS_DOWN).isEmpty());
        assertEquals(toggle.getId(), homeRow.row.getNextFocusDownId());
        assertEquals(homeRow.row.getId(), toggle.getNextFocusUpId());
        assertTrue(toggle.isEnabled());
    }

    private static ActivityController<QuickSettingsActivity> openControlCenter() {
        ActivityController<QuickSettingsActivity> control = Robolectric.buildActivity(QuickSettingsActivity.class).setup();
        layoutHost(control.get());
        return control;
    }

    private static Opening openCompact(QuickSettingsActivity center, String entry) {
        callInstanceMethod(center, "show" + Character.toUpperCase(entry.charAt(0)) + entry.substring(1));
        TvDialog dialog = getField(center, entry + "Dialog");
        assertNotNull(dialog);
        assertTrue(dialog.hasFullscreenBackdrop());
        return new Opening(dialog, getField(dialog, "fullscreen"));
    }

    private static void layoutHost(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        int width = View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY);
        decor.measure(width, height);
        decor.layout(0, 0, 1280, 720);
    }

    private static Opening open(Activity activity) {
        TvDialog dialog = new TvDialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen, false);
        FullscreenBackdrop layer = new FullscreenBackdrop(dialog.getContext(), FullscreenBackdrop.SCRIM);
        dialog.setFullscreenContent(layer);
        dialog.show();
        return new Opening(dialog, layer);
    }

    private Opening openAppMenu() {
        return openAppMenu(null);
    }

    private Opening openAppMenu(View separateLayer) {
        FrameLayout home = new FrameLayout(activity);
        home.addView(new View(activity) {
            @Override protected void onDraw(Canvas canvas) { paintHardEdge(canvas, getWidth(), getHeight()); }
        }, new FrameLayout.LayoutParams(-1, -1));
        if (separateLayer != null) home.addView(separateLayer, new FrameLayout.LayoutParams(32, 32));
        View tile = new View(activity);
        tile.setBackgroundColor(Color.BLUE);
        FrameLayout.LayoutParams tileBounds = new FrameLayout.LayoutParams(144, 96);
        tileBounds.leftMargin = 100;
        tileBounds.topMargin = 200;
        home.addView(tile, tileBounds);
        activity.setContentView(home);
        layoutHost(activity);
        AppMenuDialog menu = (AppMenuDialog) FolderSheet.list(activity, "NewPipe", null,
                Collections.singletonList(new FolderSheet.Row(null, false, "Open", null, false)), tile, index -> { });
        FullscreenBackdrop layer = getField(menu, "fullscreen");
        layoutFullscreen(layer);
        return new Opening(menu, layer);
    }

    private static void layoutFullscreen(FullscreenBackdrop layer) {
        layer.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
        layer.layout(0, 0, 1280, 720);
    }

    private static void paintHardEdge(Bitmap bitmap) {
        paintHardEdge(new Canvas(bitmap), bitmap.getWidth(), bitmap.getHeight());
    }

    private static void paintHardEdge(Canvas canvas, int width, int height) {
        canvas.drawColor(Color.BLACK);
        Paint white = new Paint();
        white.setColor(Color.WHITE);
        canvas.drawRect(0, 0, width / 2f, height, white);
    }

    private static void assertDrawsBlur(Opening menu) throws Exception {
        drainFilter();
        shadowOf(Looper.getMainLooper()).idleFor(Motion.BLUR_IN_MS + 32, TimeUnit.MILLISECONDS);
        DialogBackdrop.Frame frame = menu.frame();
        assertNotNull(frame);
        assertNotNull(frame.shader);
        int pixel = menu.drawBackgroundPixel();
        assertEquals(255, Color.alpha(pixel));
        assertTrue("Expected visible gray where StackBlur softens the edge: " + Color.red(pixel),
                Color.red(pixel) > 40 && Color.red(pixel) < 140);
    }

    private static void drainFilter() throws Exception {
        awaitFilterWorker();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void awaitFilterWorker() throws Exception {
        ThreadPoolExecutor worker = getStaticField(DialogBackdrop.class, "WORKER");
        worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private static void drainGuardStatus() throws Exception {
        ExecutorService worker = getStaticField(DesktopGuardDialog.class, "STATUS_WORK");
        for (int i = 0; i < 3; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static final class Opening {
        final TvDialog dialog;
        final FullscreenBackdrop layer;

        Opening(TvDialog dialog, FullscreenBackdrop layer) {
            this.dialog = dialog;
            this.layer = layer;
        }

        DialogBackdrop.Frame frame() { return getField(layer, "frame"); }

        boolean drawDeferred() { return layer.getViewTreeObserver().dispatchOnPreDraw(); }

        int drawScrim() {
            int[] color = {0};
            layer.onDraw(new Canvas() {
                @Override public void drawColor(int value) { color[0] = value; }
            });
            return color[0];
        }

        int drawBackgroundPixel() {
            Bitmap rendered = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
            try {
                layer.draw(new Canvas(rendered));
                return rendered.getPixel(640, 500);
            } finally {
                rendered.recycle();
            }
        }
    }

    @Implements(className = "android.view.WindowManagerImpl", isInAndroidSdk = false, minSdk = 31)
    public static final class WindowBlur {
        static boolean enabled;
        static Consumer<Boolean> listener;

        @Implementation protected boolean isCrossWindowBlurEnabled() { return enabled; }

        @Implementation protected void addCrossWindowBlurEnabledListener(Consumer<Boolean> callback) {
            listener = callback;
        }

        @Implementation protected void removeCrossWindowBlurEnabledListener(Consumer<Boolean> callback) {
            if (listener == callback) listener = null;
        }

        static void change(boolean available) {
            enabled = available;
            listener.accept(available);
        }
    }

    @Implements(PixelCopy.class)
    public static final class WindowCopy {
        static int requests;
        static Window source;
        static Bitmap bitmap;
        static PixelCopy.OnPixelCopyFinishedListener callback;

        @Implementation protected static void request(Window source, Bitmap destination,
                                                     PixelCopy.OnPixelCopyFinishedListener listener, Handler handler) {
            assertNull(callback);
            requests++;
            WindowCopy.source = source;
            bitmap = destination;
            bitmap.eraseColor(Color.BLACK);
            callback = listener;
        }

        static void finish(int result) {
            PixelCopy.OnPixelCopyFinishedListener listener = callback;
            callback = null;
            bitmap = null;
            source = null;
            listener.onPixelCopyFinished(result);
        }
    }
}
