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
import android.graphics.drawable.ColorDrawable;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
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
        useStandardMotionOnLimitedDevice();

        Opening menu = openAppMenu(new SurfaceView(activity));
        assertEquals(0x90, Color.alpha(menu.drawBackgroundPixel()));
        assertSame("SurfaceView must not prevent a copy of the Home window", activity.getWindow(), WindowCopy.source);
        paintHardEdge(WindowCopy.bitmap);
        WindowCopy.finish(PixelCopy.SUCCESS);
        assertDrawsBlur(menu);
        assertFalse(menu.frame().software);
    }

    private void useStandardMotionOnLimitedDevice() {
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
    }

    // Robolectric 4.16 starts at API 23. Exercise older branches with API 28's native rasterizer.
    private static AutoCloseable simulateSdk(int target) {
        int sdk = Build.VERSION.SDK_INT;
        setStaticField(Build.VERSION.class, "SDK_INT", target);
        return () -> setStaticField(Build.VERSION.class, "SDK_INT", sdk);
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void softwareAppMenuBlursTheCachedVideoFrameBehindTheDock() throws Exception {
        useStandardMotionOnLimitedDevice();
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = controller.get();
            VideoWallpaperPlayer player = getField(home, "videoWallpaper");
            TextureView video = getField(player, "video");
            Bitmap sample = Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888);
            paintHardEdge(sample);
            setField(player, "sampledFrame", sample);
            video.setVisibility(View.VISIBLE);
            video.bringToFront();
            View tile = addTile(home.findViewById(R.id.root));
            layoutHost(home);

            for (int sdk : new int[]{17, 19, 22}) {
                try (AutoCloseable ignored = simulateSdk(sdk)) {
                    Opening menu = showAppMenu(home, tile);
                    assertEquals(0x90, Color.alpha(menu.drawBackgroundPixel()));
                    shadowOf(Looper.getMainLooper()).idle();
                    assertDrawsBlur(menu);
                    assertTrue(menu.frame().software);
                    assertEquals(0, WindowCopy.requests);
                    assertEquals(Color.WHITE, menu.frame().bitmap.getPixel(40, 62));
                    assertEquals(Color.BLACK, menu.frame().bitmap.getPixel(120, 62));
                    assertSoftEdge(menu.drawBackdropPixel(664, 500));
                    assertEquals(Color.BLACK, sample.getPixel(128, 72));
                    assertEquals(View.VISIBLE, video.getVisibility());
                    DialogBackdrop.dismissFullscreen(home);
                }
            }
        }
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void android4ClipsTranslucentChildrenByDefaultUntilClipChildrenCanBeRead() throws Exception {
        FrameLayout home = new FrameLayout(activity);
        home.setBackgroundColor(Color.BLACK);
        home.setClipChildren(false);
        home.setPadding(0, 0, 0, 240);
        home.setClipToPadding(false);
        SurfaceView video = new SurfaceView(activity);
        video.setBackgroundColor(Color.GREEN);
        home.addView(video, new FrameLayout.LayoutParams(-1, -1));
        View white = new View(activity) {
            @Override public void draw(Canvas canvas) { canvas.drawColor(Color.WHITE); }
        };
        white.setAlpha(.5f);
        home.addView(white, new FrameLayout.LayoutParams(640, -1));
        activity.setContentView(home);
        layoutHost(activity);
        for (int sdk : new int[]{17, 19}) {
            try (AutoCloseable ignored = simulateSdk(sdk)) {
                Opening dialog = open(activity);
                captureSoftwareFrame(dialog);
                Bitmap bitmap = dialog.frame().bitmap;
                assertEquals(160, bitmap.getWidth());
                assertEquals(90, bitmap.getHeight());
                assertEquals(0xFF808080, bitmap.getPixel(40, 45));
                assertEquals(sdk == 17 ? Color.BLACK : 0xFF808080, bitmap.getPixel(120, 45));
                // Neither release can read clipToPadding, so both keep the default bottom clip.
                assertEquals(Color.BLACK, bitmap.getPixel(40, 80));
                assertEquals(View.VISIBLE, video.getVisibility());
                DialogBackdrop.dismissFullscreen(activity);
            }
        }
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void android51ReplacementPickerKeepsTheStillUnderASurfaceView() throws Exception {
        FrameLayout home = homeWithHardEdge();
        SurfaceView video = new SurfaceView(activity);
        video.setBackgroundColor(Color.GREEN);
        home.addView(video, new FrameLayout.LayoutParams(-1, -1));
        activity.setContentView(home);
        layoutHost(activity);
        try (AutoCloseable ignored = simulateSdk(22)) {
            AppLibraryDialog picker = AppLibraryDialog.picker(activity, true, false,
                    pkg -> false, "example.app", app -> { }, () -> { });
            picker.show();
            ExecutorService loader = getStaticField(AppLibraryDialog.class, "LOADER");
            loader.submit(() -> { }).get(5, TimeUnit.SECONDS);
            shadowOf(Looper.getMainLooper()).idle();
            TvDialog dialog = getField(picker, "dialog");
            Opening opening = new Opening(dialog, getField(dialog, "fullscreen"));
            captureSoftwareFrame(opening);
            assertSoftEdge(opening.drawBackdropPixel(664, 100));
            assertEquals(View.VISIBLE, video.getVisibility());
            picker.close();
        }
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void android51ControlCenterDialogsBlurBothTheDockOverVideoAndThePanel() throws Exception {
        FrameLayout home = new FrameLayout(activity);
        home.setBackgroundColor(Color.RED);
        home.addView(new TextureView(activity), new FrameLayout.LayoutParams(-1, -1));
        home.addView(new SurfaceView(activity), new FrameLayout.LayoutParams(-1, -1));
        View tile = addTile(home);
        activity.setContentView(home);
        layoutHost(activity);
        try (ActivityController<QuickSettingsActivity> control = openControlCenter();
             AutoCloseable ignored = simulateSdk(22)) {
            QuickSettingsActivity center = control.get();
            setField(center, "desktopWindow", new WeakReference<>(activity.getWindow()));
            FrameLayout panel = center.findViewById(R.id.panel);
            panel.clearAnimation();
            panel.setForeground(new ColorDrawable(Color.GREEN));
            for (String entry : new String[]{"keyMapping", "desktopGuard", "about", "openOnStart"}) {
                DialogBackdrop.invalidateRecent(center.getWindow());
                Opening dialog = openControlDialog(center, entry);
                captureSoftwareFrame(dialog);
                assertTrue(dialog.frame().underlaySoftware);
                // Sample three thumbnail pixels away from each edge, beyond bilinear interpolation.
                int[] origin = new int[2];
                tile.getLocationOnScreen(origin);
                int dockEdge = dialog.drawBackdropPixel(origin[0] + 24, origin[1] + tile.getHeight() / 2);
                assertEquals(255, Color.alpha(dockEdge));
                assertTrue(entry + " should mix the blue Dock tile into Home",
                        Color.red(dockEdge) > 40 && Color.blue(dockEdge) > 40);
                panel.getLocationOnScreen(origin);
                int panelEdge = dialog.drawBackdropPixel(origin[0] - 24, origin[1] + panel.getHeight() / 2);
                assertEquals(255, Color.alpha(panelEdge));
                assertTrue(entry + " should mix the green panel into Home",
                        Color.red(panelEdge) > 40 && Color.green(panelEdge) > 30);
                dialog.dialog.dismiss();
            }
        }
    }

    private static void captureSoftwareFrame(Opening dialog) throws Exception {
        layoutFullscreen(dialog.layer);
        dialog.drawScrim();
        shadowOf(Looper.getMainLooper()).idle();
        drainFilter();
        shadowOf(Looper.getMainLooper()).idleFor(Motion.BLUR_IN_MS + 32, TimeUnit.MILLISECONDS);
        assertEquals(0, WindowCopy.requests);
        assertNotNull(dialog.frame());
        assertNotNull(dialog.frame().shader);
        assertTrue(dialog.frame().software);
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
                Opening dialog = openControlDialog(center, entry);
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
            Opening dialog = openControlDialog(center, "keyMapping");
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
            Opening dialog = openControlDialog(center, "desktopGuard");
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
            Opening dialog = openControlDialog(center, "keyMapping");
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
            Opening dialog = openControlDialog(center, "keyMapping");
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
            for (String entry : new String[]{"about", "openOnStart"}) {
                Opening opening = openControlDialog(center, entry);
                assertSame(center.getWindow(), WindowCopy.source);
                WindowCopy.finish(PixelCopy.SUCCESS);
                assertSame(activity.getWindow(), WindowCopy.source);
                WindowCopy.finish(PixelCopy.SUCCESS);
                drainFilter();
                assertNotNull(opening.frame());
                control.pause();
                assertFalse(opening.dialog.isShowing());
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

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void failedAndEmptySoftwareCapturesKeepTheOriginalScrimAndAllowAnotherCapture() throws Exception {
        activity.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        for (int sdk : new int[]{17, 19, 23}) {
            try (AutoCloseable ignored = simulateSdk(sdk)) {
                assertSoftwareFallback(new NoSuchMethodError("vendor view"), 0x57080A10);
                assertSoftwareFallback(new OutOfMemoryError("software view"), 0x57080A10);
                assertSoftwareFallback(null, 0x90090B14);

                activity.setContentView(homeWithHardEdge());
                layoutHost(activity);
                Opening next = open(activity);
                captureSoftwareFrame(next);
                assertSoftEdge(next.drawBackdropPixel(640, 500));
                DialogBackdrop.dismissFullscreen(activity);
            }
        }
    }

    private void assertSoftwareFallback(Error failure, int scrim) throws Exception {
        boolean[] attempted = {false};
        activity.setContentView(new View(activity) {
            @Override public void draw(Canvas canvas) {
                if (canvas.getWidth() != 160) return;
                attempted[0] = true;
                if (failure != null) throw failure;
                // Leave the transparent window empty.
            }
        });
        layoutHost(activity);
        Opening dialog = failure == null ? showAppMenu(activity, null) : open(activity);
        assertTrue(dialog.dialog.isShowing());
        assertFalse(dialog.drawDeferred());
        assertFalse(attempted[0]);
        assertEquals(scrim, dialog.drawScrim());
        shadowOf(Looper.getMainLooper()).idle();
        drainFilter();
        assertTrue(attempted[0]);
        assertEquals(0, WindowCopy.requests);
        assertNull(dialog.frame());
        assertEquals(scrim, dialog.drawScrim());
        assertTrue(dialog.dialog.isShowing());
        dialog.dialog.dismiss();
    }

    @Test @Config(sdk = 28)
    public void captureSetupFailureDoesNotPreventShowOrRetainFirstDrawWork() throws Exception {
        try (AutoCloseable ignored = simulateSdk(19)) {
            TvDialog dialog = new TvDialog(activity);
            FullscreenBackdrop layer = new FullscreenBackdrop(dialog.getContext(), FullscreenBackdrop.SCRIM) {
                @Override void afterFirstDraw(Runnable work) {
                    super.afterFirstDraw(work);
                    throw new OutOfMemoryError("prepare capture");
                }
            };
            dialog.setFullscreenContent(layer);
            dialog.show();
            assertTrue(dialog.isShowing());
            assertNull(getField(dialog, "backdrop"));
            assertNull(getField(layer, "firstDrawWork"));
            assertEquals(0x57080A10, new Opening(dialog, layer).drawScrim());
        }
    }

    @Test @Config(sdk = 28) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void workerStartupOomLeavesTheScrimAndReleasesTheQueuedThumbnail() throws Exception {
        activity.setContentView(homeWithHardEdge());
        layoutHost(activity);
        try (AutoCloseable ignored = simulateSdk(17)) {
            ThreadPoolExecutor worker = getStaticField(DialogBackdrop.class, "WORKER");
            ThreadFactory factory = worker.getThreadFactory();
            long keepAlive = worker.getKeepAliveTime(TimeUnit.NANOSECONDS);
            Opening dialog = open(activity);
            try {
                // Retire the shared worker so this capture must start a new thread.
                Thread previous = worker.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
                worker.setKeepAliveTime(1, TimeUnit.MILLISECONDS);
                previous.join(5000);
                assertFalse(previous.isAlive());
                worker.setThreadFactory(task -> { throw new OutOfMemoryError("worker thread"); });
                assertEquals(0x57080A10, dialog.drawScrim());
                shadowOf(Looper.getMainLooper()).idle();
            } finally {
                worker.setThreadFactory(factory);
                worker.setKeepAliveTime(keepAlive, TimeUnit.NANOSECONDS);
            }
            assertTrue(worker.getQueue().isEmpty());
            assertEquals(0, (int) getStaticField(DialogBackdrop.class, "activeCaptures"));
            assertTrue(dialog.dialog.isShowing());
            assertNull(dialog.frame());
            assertEquals(0x57080A10, dialog.drawScrim());
            dialog.dialog.dismiss();
            captureSoftwareFrame(open(activity));
        }
    }

    @Test public void coldGuardUsesPersistedSwitchAndBlocksChangesUntilStatusArrives() throws Exception {
        android.content.SharedPreferences prefs = activity.getSharedPreferences("desktop_watchdog", Context.MODE_PRIVATE);
        prefs.edit().putBoolean("enabled", false).putBoolean("home_visible", true).apply();
        DesktopGuardDialog dialog = new DesktopGuardDialog(activity, intent -> {
            throw new AssertionError("Unverified guard cannot open setup");
        });
        try {
            dialog.show();
            GuardToggleButton button = getField(dialog, "toggleButton");
            View toggle = getField(dialog, "toggle");
            CompactSettingsSheet.Link revival = getField(dialog, "revival");
            assertFalse(button.isChecked());
            assertFalse(button.isEnabled());
            assertFalse(toggle.isEnabled());
            assertFalse(revival.row.isEnabled());
            toggle.performClick();
            button.performClick();
            revival.row.performClick();
            assertFalse(button.isChecked());
            assertFalse(DesktopGuard.enabled(activity));
            assertTrue(prefs.getBoolean("home_visible", false));
            drainGuardStatus(dialog);
            assertTrue(toggle.isEnabled());
            assertTrue(button.isEnabled());
            assertFalse(button.isChecked());
        } finally {
            dialog.dismiss();
        }
        prefs.edit().putBoolean("enabled", true).apply();
        DesktopGuardDialog next = new DesktopGuardDialog(activity, intent -> false);
        GuardToggleButton initial = getField(next, "toggleButton");
        assertTrue(initial.isChecked());
        assertFalse(initial.isEnabled());
        next.dismiss();
    }

    @Implements(value = HomeGuardConflict.class, isInAndroidSdk = false)
    public static class GuardServices {
        static volatile boolean fail;
        static volatile CountDownLatch blocked;
        static final CountDownLatch started = new CountDownLatch(1);

        @Implementation protected static String enabledServices(Context app) {
            if (fail) throw new SecurityException("Status unavailable");
            CountDownLatch gate = blocked;
            if (gate != null) {
                started.countDown();
                // Simulate a vendor call that does not stop on Future.cancel(true).
                while (true) {
                    try {
                        if (!gate.await(10, TimeUnit.SECONDS)) throw new AssertionError("Guard test timed out");
                        break;
                    } catch (InterruptedException ignored) { }
                }
            }
            return "";
        }
    }

    @Test @Config(shadows = GuardServices.class)
    public void guardFailureRestoresLocalControlAndRetriesWithoutUsingUnverifiedPermissions() throws Exception {
        GuardServices.fail = true;
        DesktopGuardDialog dialog = new DesktopGuardDialog(activity, intent -> {
            throw new AssertionError("Unverified links should only retry the check");
        });
        try {
            dialog.show();
            drainGuardStatus(dialog);
            assertNull(getField(dialog, "shown"));
            GuardToggleButton button = getField(dialog, "toggleButton");
            View toggle = getField(dialog, "toggle");
            assertTrue(button.isEnabled());
            assertTrue(toggle.isFocusable());
            assertTrue(toggle.performClick());
            drainGuardStatus(dialog);
            assertFalse(DesktopGuard.enabled(activity));
            assertFalse(button.isChecked());
            GuardServices.fail = false;
            CompactSettingsSheet.Link retry = getField(dialog, "revival");
            assertTrue(retry.row.isEnabled());
            assertTrue(retry.row.performClick());
            drainGuardStatus(dialog);
            assertNotNull(getField(dialog, "shown"));
            assertFalse(retry.row.isEnabled());
        } finally {
            GuardServices.fail = false;
            dialog.dismiss();
        }
    }

    @Test @Config(shadows = GuardServices.class)
    public void guardTimeoutFreesControlsAndAnotherCheckCanFinishBeforeTheStuckCall() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        GuardServices.blocked = gate;
        DesktopGuardDialog dialog = new DesktopGuardDialog(activity, ignored -> false);
        try {
            dialog.show();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(GuardServices.started.await(5, TimeUnit.SECONDS));
            Runnable oldTimeout = getField(dialog, "statusTimeout");
            Future<?> stuck = getField(dialog, "statusTask");
            View toggle = getField(dialog, "toggle");
            assertFalse(toggle.isEnabled());
            shadowOf(Looper.getMainLooper()).idleFor(2500, TimeUnit.MILLISECONDS);
            assertFalse((Boolean) getField(dialog, "checking"));
            assertTrue(stuck.isCancelled());
            assertTrue(toggle.isEnabled());
            GuardServices.blocked = null;
            dialog.refresh();
            oldTimeout.run();
            assertTrue((Boolean) getField(dialog, "checking"));
            drainGuardStatus(dialog);
            assertNotNull(getField(dialog, "shown"));
            dialog.onPageReturned();
            dialog.dismiss();
            assertFalse((Boolean) getField(dialog, "checking"));
            assertNull(getField(dialog, "statusTask"));
            shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS);
            assertFalse(toggle.isEnabled());
        } finally {
            GuardServices.blocked = null;
            gate.countDown();
            dialog.dismiss();
        }
    }

    @Test public void saturatedGuardWorkerLeavesRetryAndToggleAvailable() throws Exception {
        PageWorker worker = getStaticField(DesktopGuardDialog.class, "STATUS_WORK");
        CountDownLatch release = new CountDownLatch(1);
        Runnable block = () -> {
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        };
        DesktopGuardDialog dialog = new DesktopGuardDialog(activity, ignored -> false);
        try {
            Future<?> first = worker.submit(block);
            Future<?> second = worker.submit(block);
            dialog.show();
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse((Boolean) getField(dialog, "checking"));
            assertNull(getField(dialog, "statusTimeout"));
            assertTrue(((View) getField(dialog, "toggle")).isEnabled());
            assertTrue(((CompactSettingsSheet.Link) getField(dialog, "revival")).row.isFocusable());
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            dialog.dismiss();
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
        drainGuardStatus(dialog);
        assertFalse(activity.getString(R.string.watchdog_default_ready).contentEquals(message.getText()));

        packages.setComponentEnabledSetting(home, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
        assertTrue(HomeSettingsActivity.isDefaultHome(activity));
        dialog.onPageReturned();
        assertFalse(activity.getString(R.string.watchdog_default_ready).contentEquals(message.getText()));
        drainGuardStatus(dialog);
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

    private static Opening openControlDialog(QuickSettingsActivity center, String entry) {
        callInstanceMethod(center, "show" + Character.toUpperCase(entry.charAt(0)) + entry.substring(1));
        TvDialog dialog;
        if ("about".equals(entry) || "openOnStart".equals(entry)) {
            DialogSlot<?> slot = getField(center, "infoDialog");
            dialog = getField(slot, "current");
        } else {
            dialog = getField(center, entry + "Dialog");
        }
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

    private FrameLayout homeWithHardEdge() {
        FrameLayout home = new FrameLayout(activity);
        home.addView(new View(activity) {
            @Override protected void onDraw(Canvas canvas) { paintHardEdge(canvas, getWidth(), getHeight()); }
        }, new FrameLayout.LayoutParams(-1, -1));
        return home;
    }

    private Opening openAppMenu(View separateLayer) {
        FrameLayout home = homeWithHardEdge();
        if (separateLayer != null) home.addView(separateLayer, new FrameLayout.LayoutParams(32, 32));
        View tile = addTile(home);
        activity.setContentView(home);
        layoutHost(activity);
        return showAppMenu(activity, tile);
    }

    private static View addTile(FrameLayout home) {
        View tile = new View(home.getContext());
        tile.setBackgroundColor(Color.BLUE);
        FrameLayout.LayoutParams tileBounds = new FrameLayout.LayoutParams(144, 96);
        tileBounds.leftMargin = 100;
        tileBounds.topMargin = 200;
        home.addView(tile, tileBounds);
        return tile;
    }

    private static Opening showAppMenu(Activity activity, View tile) {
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
        assertSoftEdge(menu.drawBackgroundPixel());
    }

    private static void assertSoftEdge(int pixel) {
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

    private static void drainGuardStatus(DesktopGuardDialog dialog) throws Exception {
        for (int i = 0; i < 3; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            Future<?> task = getField(dialog, "statusTask");
            if (task == null) break;
            task.get(5, TimeUnit.SECONDS);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse((Boolean) getField(dialog, "checking"));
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

        int drawBackdropPixel(int x, int y) {
            Bitmap rendered = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(rendered);
                canvas.translate(-x, -y);
                layer.onDraw(canvas);
                return rendered.getPixel(0, 0);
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
