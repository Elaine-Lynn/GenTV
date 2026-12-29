package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.getStaticField;

import android.app.Activity;
import android.app.Application;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;

import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class,
        shadows = FullscreenDialogTest.WindowCopy.class)
public class FullscreenDialogTest {
    private ActivityController<Activity> host;
    private Activity activity;

    @Before public void setUp() {
        WindowCopy.requests = 0;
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
        Opening folder = open(activity);
        assertTrue(folder.drawDeferred());
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        DialogBackdrop.Frame first = folder.frame();
        assertNotNull(first);
        assertFalse(folder.drawDeferred());
        folder.dialog.dismiss();

        Opening manage = open(activity);
        assertEquals(1, WindowCopy.requests);
        assertSame(first, manage.frame());
        assertFalse(manage.drawDeferred());

        manage.dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        assertTrue(open(activity).drawDeferred());
        assertEquals(2, WindowCopy.requests);
    }

    @Test public void timedOutOpeningShowsItsScrimThenAppliesAndCachesTheLateFrame() throws Exception {
        Opening dialog = open(activity);
        assertTrue(dialog.drawDeferred());
        reachFirstFrameTimeout();
        assertTrue(dialog.dialog.isShowing());
        assertFalse(dialog.drawDeferred());
        assertNull(dialog.frame());

        shadowOf(Looper.getMainLooper()).idleFor(75, TimeUnit.MILLISECONDS);
        Bitmap late = WindowCopy.bitmap;
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        DialogBackdrop.Frame frame = dialog.frame();
        assertNotNull(frame);
        assertSame(late, frame.bitmap);
        assertFalse(late.isRecycled());
        assertFalse(dialog.drawDeferred());

        dialog.dialog.dismiss();
        Opening next = open(activity);
        assertEquals(1, WindowCopy.requests);
        assertSame(frame, next.frame());
    }

    @Test public void dismissAfterTimeoutDiscardsTheFrameQueuedByTheFilter() throws Exception {
        Opening dialog = open(activity);
        reachFirstFrameTimeout();
        Bitmap late = WindowCopy.bitmap;
        WindowCopy.finish(PixelCopy.SUCCESS);
        awaitFilterWorker();
        dialog.dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(late.isRecycled());
        assertNull(dialog.frame());
    }

    @Test public void failedPixelCopySkipsCanvasWhileTheVideoTextureIsVisible() throws Exception {
        FrameLayout root = new FrameLayout(activity);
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
        reachFirstFrameTimeout();
        Bitmap late = WindowCopy.bitmap;
        DialogBackdrop.dismissFullscreen(activity);
        assertFalse(pending.dialog.isShowing());
        WindowCopy.finish(PixelCopy.SUCCESS);
        assertTrue(late.isRecycled());
        assertNull(pending.frame());

        assertTrue(open(activity).drawDeferred());
        assertEquals(2, WindowCopy.requests);
    }

    @Test public void hostCleanupDropsThePreviouslyReusableFrame() throws Exception {
        Opening first = open(activity);
        WindowCopy.finish(PixelCopy.SUCCESS);
        drainFilter();
        assertNotNull(first.frame());
        DialogBackdrop.dismissFullscreen(activity);
        assertNull(first.frame());

        assertTrue(open(activity).drawDeferred());
        assertEquals(2, WindowCopy.requests);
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

    private static void drainFilter() throws Exception {
        awaitFilterWorker();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void awaitFilterWorker() throws Exception {
        ThreadPoolExecutor worker = getStaticField(DialogBackdrop.class, "WORKER");
        worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private static void reachFirstFrameTimeout() {
        shadowOf(Looper.getMainLooper()).idleFor(FullscreenBackdrop.FIRST_FRAME_TIMEOUT_MS, TimeUnit.MILLISECONDS);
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
    }

    @Implements(PixelCopy.class)
    public static final class WindowCopy {
        static int requests;
        static Bitmap bitmap;
        static PixelCopy.OnPixelCopyFinishedListener callback;

        @Implementation protected static void request(Window source, Bitmap destination,
                                                     PixelCopy.OnPixelCopyFinishedListener listener, Handler handler) {
            assertNull(callback);
            requests++;
            bitmap = destination;
            callback = listener;
        }

        static void finish(int result) {
            PixelCopy.OnPixelCopyFinishedListener listener = callback;
            callback = null;
            bitmap = null;
            listener.onPixelCopyFinished(result);
        }
    }
}
