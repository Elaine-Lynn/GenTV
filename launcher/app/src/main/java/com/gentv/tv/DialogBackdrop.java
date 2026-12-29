package com.gentv.tv;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Shares recent fullscreen captures of the same window. Filtering runs on a single bounded worker. */
final class DialogBackdrop implements View.OnAttachStateChangeListener {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
            0, 1, 5, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2));
    private static final int MAX_EDGE = 384;
    private static final long SPOTLIGHT_REUSE_MS = 400;
    private static int pending;
    private static final ArrayList<WeakReference<TvDialog>> dialogs = new ArrayList<>();
    private static final WeakHashMap<View, Boolean> blurPanels = new WeakHashMap<>();
    private static final WeakHashMap<Window, Frame> recentSpotlights = new WeakHashMap<>();

    private final View panel;
    private final QuickSettingsGlass.GlassSurfaceDrawable surface;
    private final Window source;
    private final Window underlay;
    private final View sourceView;
    private final boolean spotlight;
    private final boolean shareSpotlight;
    private final Consumer<Frame> display;
    private final DialogBlur.Snapshot<Frame> snapshot;
    private final Runnable retryCapture = this::capture;
    private final DialogBlur.Attachment attachment = new DialogBlur.Attachment();
    private Window nativeWindow;

    static Activity activity(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        return null;
    }

    static Window hostWindow(Activity host) {
        if (host == null) return null;
        for (int i = dialogs.size() - 1; i >= 0; i--) {
            TvDialog dialog = dialogs.get(i).get();
            if (dialog == null) {
                dialogs.remove(i);
            } else if (dialog.host == host && dialog.isShowing()) {
                View decor = dialog.getWindow().peekDecorView();
                if (decor != null && decor.getWindowToken() != null && decor.isShown()) return dialog.getWindow();
            }
        }
        return host.getWindow();
    }

    static void opened(TvDialog dialog) { dialogs.add(new WeakReference<>(dialog)); }

    static void closed(TvDialog dialog) {
        for (int i = dialogs.size() - 1; i >= 0; i--) {
            TvDialog open = dialogs.get(i).get();
            if (open == null || open == dialog) dialogs.remove(i);
        }
    }

    static void dismissFullscreen(Activity host) {
        recentSpotlights.remove(host.getWindow());
        for (WeakReference<TvDialog> reference : new ArrayList<>(dialogs)) {
            TvDialog dialog = reference.get();
            if (dialog != null && dialog.host == host && dialog.hasFullscreenBackdrop()) dialog.dismiss();
        }
    }

    static DialogBackdrop spotlight(View panel, Window source, Consumer<Frame> display) {
        return new DialogBackdrop(panel, null, source, null, null, display, true, true, null);
    }

    static DialogBackdrop fullscreenPanel(View panel, Window source, Window desktop, Consumer<Frame> display) {
        return new DialogBackdrop(panel, null, source, null, null, display, true, false, desktop);
    }

    DialogBackdrop(View panel, QuickSettingsGlass.GlassSurfaceDrawable surface, Window source, View sourceView, Window target) {
        this(panel, surface, source, sourceView, target, surface::setFrame, false, false, null);
    }

    private DialogBackdrop(View panel, QuickSettingsGlass.GlassSurfaceDrawable surface, Window source,
                           View sourceView, Window target, Consumer<Frame> display, boolean spotlight,
                           boolean shareSpotlight, Window underlay) {
        this.panel = panel;
        this.surface = surface;
        this.source = source;
        this.underlay = underlay;
        this.sourceView = sourceView;
        this.spotlight = spotlight;
        this.shareSpotlight = shareSpotlight;
        this.display = display;
        snapshot = new DialogBlur.Snapshot<>(frame -> {
            if (!spotlight || frame == null) display.accept(frame);
            else {
                if (shareSpotlight) {
                    frame.readyAt = SystemClock.uptimeMillis();
                    recentSpotlights.put(source, frame);
                }
                showSpotlight(frame);
            }
        }, frame -> frame.bitmap.recycle());
        // FullscreenBackdrop releases its capture when the layer is cleared or detached.
        if (spotlight) return;
        panel.addOnAttachStateChangeListener(this);
        if (Build.VERSION.SDK_INT < 21) return;
        Context context = panel.getContext();
        Config config = Config.load(context);
        View decor = sourceDecor();
        boolean reduced = config.reducedMotion || !CompatApi.animatorsEnabled(context);
        boolean nested = hasBlurredUnderlay(decor);
        if (nested) blurPanels.put(panel, true);
        if (DialogBlur.mode(Build.VERSION.SDK_INT, reduced, target != null, false, nested) == DialogBlur.GLASS) return;

        if (Build.VERSION.SDK_INT >= 31 && target != null) {
            nativeWindow = target;
            blurPanels.put(panel, true);
            if (panel.isAttachedToWindow()) onViewAttachedToWindow(panel);
        } else if (decor != null) {
            blurPanels.put(panel, true);
            capture();
        }
    }

    void startSpotlight(Window target) {
        Config config = Config.load(panel.getContext());
        View decor = sourceDecor();
        if (!TileSpotlight.blurEnabled(Build.VERSION.SDK_INT, config.animations) || !captureReady(decor)) {
            display.accept(null);
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && target != null && startNative(target)) return;
        startSpotlightSnapshot(decor);
    }

    private void startSpotlightSnapshot(View decor) {
        Frame recent = shareSpotlight ? recentSpotlights.get(source) : null;
        if (recent != null && captureReady(decor) && SystemClock.uptimeMillis() - recent.readyAt < SPOTLIGHT_REUSE_MS
                && recent.matches(decor) && (!recent.software || !hasVideoLayer(decor, true))) {
            showSpotlight(recent);
            return;
        }
        if (shareSpotlight) recentSpotlights.remove(source);
        capture();
    }

    private void showSpotlight(Frame frame) {
        blurPanels.put(panel, true);
        display.accept(frame);
    }

    private static boolean hasBlurredUnderlay(View source) {
        if (source == null) return false;
        for (View blurred : blurPanels.keySet()) {
            if (blurred == null || blurred.getWindowToken() == null || !blurred.isShown()) continue;
            if (blurred == source
                    || source instanceof ViewGroup && CompatApi.isDescendantOf((ViewGroup) source, blurred)
                    || blurred instanceof ViewGroup && CompatApi.isDescendantOf((ViewGroup) blurred, source)) return true;
        }
        return false;
    }

    private void nativeChanged(boolean enabled) {
        if (enabled) {
            MAIN.removeCallbacks(retryCapture);
            snapshot.clear();
            blurPanels.put(panel, true);
        } else if (spotlight) {
            blurPanels.remove(panel);
            startSpotlightSnapshot(sourceDecor());
        } else {
            capture();
        }
    }

    private void capture() {
        boolean pixelCopy = DialogBlur.usesPixelCopy(Build.VERSION.SDK_INT, sourceView == null);
        View decor = sourceDecor();
        // PixelCopy sees window textures. A software Canvas omits video layers entirely.
        if (!captureReady(decor) || hasVideoLayer(decor, !pixelCopy)) {
            if (spotlight) display.accept(null);
            return;
        }
        if (pending >= 2) {
            if (spotlight) MAIN.postDelayed(retryCapture, 16);
            return;
        }

        int[] origin = new int[2];
        decor.getLocationOnScreen(origin);
        int width = decor.getWidth(), height = decor.getHeight();
        int sample = spotlight ? TileSpotlight.BLUR_SAMPLE : DialogBlur.SAMPLE;
        int radius = spotlight ? TileSpotlight.BLUR_RADIUS : DialogBlur.RADIUS;
        float limit = Math.min(1f, (float) MAX_EDGE / DialogBlur.sampleSize(Math.max(width, height), sample));
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(Math.max(1, Math.round(DialogBlur.sampleSize(width, sample) * limit)),
                    Math.max(1, Math.round(DialogBlur.sampleSize(height, sample) * limit)), Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError unavailable) {
            if (spotlight) display.accept(null);
            return;
        }
        Frame frame = new Frame(bitmap, origin[0], origin[1], width, height);
        int ticket = snapshot.begin();
        WeakReference<DialogBackdrop> receiver = new WeakReference<>(this);
        pending++;
        if (pixelCopy && Build.VERSION.SDK_INT >= 26) {
            try {
                Api26.copy(source, bitmap, ok -> copied(receiver, frame, ticket, radius, ok));
            } catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) {
                copied(receiver, frame, ticket, radius, false);
            }
        } else {
            if (drawSnapshot(decor, frame)) filterCapture(receiver, frame, ticket, radius);
            else complete(receiver, frame, ticket, false);
        }
    }

    private View sourceDecor() {
        return sourceView != null ? sourceView : source == null ? null : source.peekDecorView();
    }

    private static boolean captureReady(View decor) {
        return decor != null && decor.getWindowToken() != null && decor.getWidth() > 0 && decor.getHeight() > 0;
    }

    private static void copied(WeakReference<DialogBackdrop> receiver, Frame frame, int ticket, int radius, boolean ok) {
        DialogBackdrop backdrop = receiver.get();
        if (backdrop != null && backdrop.snapshot.isCurrent(ticket)) {
            View decor = backdrop.sourceDecor();
            if (ok || (captureReady(decor) && frame.matches(decor)
                    && !hasVideoLayer(decor, true) && drawSnapshot(decor, frame))) {
                backdrop.filterCapture(receiver, frame, ticket, radius);
                return;
            }
        }
        complete(receiver, frame, ticket, false);
    }

    private static boolean drawSnapshot(View decor, Frame frame) {
        frame.software = true;
        try {
            // Draw on the UI thread at thumbnail size; clear any partial PixelCopy first.
            Bitmap bitmap = frame.bitmap;
            bitmap.eraseColor(Color.TRANSPARENT);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale((float) bitmap.getWidth() / frame.width, (float) bitmap.getHeight() / frame.height);
            decor.draw(canvas);
        } catch (Throwable unavailable) {
            // A vendor view or a hardware-only bitmap can fail during a software draw.
            Log.w("DialogBackdrop", "Could not draw backdrop", unavailable);
            return false;
        }
        return true;
    }

    private void filterCapture(WeakReference<DialogBackdrop> receiver, Frame panelFrame, int ticket, int radius) {
        if (underlay == null) {
            filter(receiver, panelFrame, ticket, radius);
            return;
        }
        // PixelCopy reads a single window's surface. Compose the launcher beneath the translucent
        // Control Center at thumbnail size so StackBlur also softens the desktop and panel edges.
        View desktop = underlay.peekDecorView();
        boolean pixelCopy = DialogBlur.usesPixelCopy(Build.VERSION.SDK_INT, true);
        if (!captureReady(desktop) || !panelFrame.matches(desktop) || hasVideoLayer(desktop, !pixelCopy)) {
            complete(receiver, panelFrame, ticket, false);
            return;
        }
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(panelFrame.bitmap.getWidth(), panelFrame.bitmap.getHeight(), Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError unavailable) {
            complete(receiver, panelFrame, ticket, false);
            return;
        }
        Frame desktopFrame = new Frame(bitmap, panelFrame.x, panelFrame.y, panelFrame.width, panelFrame.height);
        if (pixelCopy) {
            try {
                Api26.copy(underlay, bitmap, ok -> compose(receiver, panelFrame, desktopFrame, ticket, radius, ok));
                return;
            } catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) {
                // Try a software capture if it can include all visible layers.
            }
        }
        compose(receiver, panelFrame, desktopFrame, ticket, radius, false);
    }

    private static void compose(WeakReference<DialogBackdrop> receiver, Frame panelFrame, Frame desktopFrame,
                                int ticket, int radius, boolean copied) {
        DialogBackdrop backdrop = receiver.get();
        boolean ready = false;
        if (backdrop != null && backdrop.snapshot.isCurrent(ticket)) {
            View desktop = backdrop.underlay.peekDecorView();
            if (copied || (captureReady(desktop) && desktopFrame.matches(desktop)
                    && !hasVideoLayer(desktop, true) && drawSnapshot(desktop, desktopFrame))) {
                try {
                    new Canvas(desktopFrame.bitmap).drawBitmap(panelFrame.bitmap, 0f, 0f, null);
                    ready = true;
                } catch (RuntimeException | OutOfMemoryError unavailable) {
                    // Leave the live windows visible through the scrim.
                }
            }
        }
        panelFrame.bitmap.recycle();
        if (!ready) {
            complete(receiver, desktopFrame, ticket, false);
            return;
        }
        desktopFrame.underlaySoftware = desktopFrame.software;
        desktopFrame.software = panelFrame.software;
        filter(receiver, desktopFrame, ticket, radius);
    }

    private static boolean hasVideoLayer(View view, boolean software) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f) return false;
        if (view instanceof SurfaceView || (software && view instanceof TextureView)) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasVideoLayer(group.getChildAt(i), software)) return true;
            }
        }
        return false;
    }

    private static void filter(WeakReference<DialogBackdrop> receiver, Frame frame, int ticket, int radius) {
        WORKER.execute(() -> {
            boolean ready = false;
            Bitmap bitmap = frame.bitmap;
            try {
                int w = bitmap.getWidth(), h = bitmap.getHeight();
                int[] pixels = new int[w * h];
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
                DialogBlur.blur(pixels, w, h, radius);
                bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
                ready = true;
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                // The smoked glass already drawn above the live host remains usable.
            }
            boolean success = ready;
            MAIN.post(() -> complete(receiver, frame, ticket, success));
        });
    }

    private static void complete(WeakReference<DialogBackdrop> receiver, Frame frame, int ticket, boolean success) {
        pending--;
        DialogBackdrop backdrop = receiver.get();
        if (backdrop == null) {
            frame.bitmap.recycle();
            return;
        }
        boolean currentSpotlight = backdrop.spotlight && backdrop.snapshot.isCurrent(ticket);
        if (success && currentSpotlight) {
            View decor = backdrop.sourceDecor();
            success = captureReady(decor) && frame.matches(decor) && (!frame.software || !hasVideoLayer(decor, true));
            if (success && backdrop.underlay != null) {
                View desktop = backdrop.underlay.peekDecorView();
                success = captureReady(desktop) && frame.matches(desktop) && !hasVideoLayer(desktop, frame.underlaySoftware);
            }
        }
        if (success && backdrop.snapshot.isCurrent(ticket)) {
            try {
                frame.shader = new BitmapShader(frame.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                success = false;
            }
        }
        backdrop.snapshot.finish(ticket, frame, success);
        if (!success && currentSpotlight) backdrop.display.accept(null);
    }

    void close() {
        nativeWindow = null;
        attachment.release();
        MAIN.removeCallbacks(retryCapture);
        blurPanels.remove(panel);
        // A displayed bitmap may still be referenced by a hardware display list. Release references here.
        snapshot.close();
        if (!spotlight) panel.removeOnAttachStateChangeListener(this);
    }

    @Override public void onViewAttachedToWindow(View view) {
        Window target = nativeWindow;
        if (Build.VERSION.SDK_INT < 31 || target == null) return;
        if (!startNative(target)) capture();
    }

    @TargetApi(31)
    private boolean startNative(Window target) {
        try {
            attachment.attach(() -> Api31.observe(target, spotlight, surface == null ? 0f : surface.radius, this));
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            // The local snapshot still works on firmware without a usable cross-window compositor.
            return false;
        }
    }

    @Override public void onViewDetachedFromWindow(View view) { close(); }

    static final class Frame {
        final Bitmap bitmap;
        final int x, y, width, height;
        BitmapShader shader;
        long readyAt;
        boolean software;
        boolean underlaySoftware;
        private final Matrix matrix = new Matrix();
        private final int[] origin = new int[2], clip = new int[4];

        Frame(Bitmap bitmap, int x, int y, int width, int height) {
            this.bitmap = bitmap;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        boolean matches(View decor) {
            decor.getLocationOnScreen(origin);
            return !bitmap.isRecycled() && x == origin[0] && y == origin[1]
                    && width == decor.getWidth() && height == decor.getHeight();
        }

        void draw(View panel, Canvas canvas, RectF bounds, float radius, Paint paint) {
            panel.getLocationOnScreen(origin);
            if (!DialogBlur.clip(x, y, width, height, origin[0], origin[1],
                    (int) bounds.left, (int) bounds.top, (int) bounds.right, (int) bounds.bottom, clip)) return;
            matrix.setScale((float) width / bitmap.getWidth(), (float) height / bitmap.getHeight());
            matrix.postTranslate(x - origin[0], y - origin[1]);
            shader.setLocalMatrix(matrix);
            paint.setShader(shader);
            int saved = canvas.save();
            canvas.clipRect(clip[0], clip[1], clip[2], clip[3]);
            canvas.drawRoundRect(bounds, radius, radius, paint);
            canvas.restoreToCount(saved);
            paint.setShader(null);
        }
    }

    private interface CopyResult { void received(boolean ok); }

    @TargetApi(26)
    private static final class Api26 {
        static void copy(Window window, Bitmap bitmap, CopyResult done) {
            PixelCopy.request(window, bitmap, result -> done.received(result == PixelCopy.SUCCESS), MAIN);
        }
    }

    @TargetApi(31)
    private static final class Api31 {
        static Runnable observe(Window window, boolean fullscreen, float cornerRadius, DialogBackdrop backdrop) {
            WindowManager manager = window.getWindowManager();
            if (!fullscreen) {
                GradientDrawable shape = new GradientDrawable();
                shape.setColor(0x010D101A);
                shape.setCornerRadius(cornerRadius);
                window.setBackgroundDrawable(shape);
            }
            int size = fullscreen ? TileSpotlight.BLUR_SAMPLE * TileSpotlight.BLUR_RADIUS : DialogBlur.SAMPLE * DialogBlur.RADIUS;
            int radius = Math.min(80, Math.round(size
                    * window.getContext().getResources().getDisplayMetrics().density));
            final Boolean[] last = {null};
            final boolean[] listening = {true};
            java.util.function.Consumer<Boolean> observer = enabled -> {
                if (listening[0] && !enabled.equals(last[0])) {
                    last[0] = enabled;
                    boolean applied = false;
                    try {
                        apply(window, fullscreen, enabled ? radius : 0);
                        applied = enabled;
                    } catch (RuntimeException | LinkageError unavailable) {
                        // The snapshot path also covers firmware that rejects native blur attributes.
                    }
                    backdrop.nativeChanged(applied);
                }
            };
            Runnable unregister = () -> {
                listening[0] = false;
                try { manager.removeCrossWindowBlurEnabledListener(observer); }
                catch (RuntimeException | LinkageError unavailable) { /* Window may already be gone. */ }
                try { apply(window, fullscreen, 0); }
                catch (RuntimeException | LinkageError unavailable) { /* Window may already be gone. */ }
            };
            try {
                manager.addCrossWindowBlurEnabledListener(observer);
                observer.accept(manager.isCrossWindowBlurEnabled());
            } catch (RuntimeException | LinkageError unavailable) {
                unregister.run();
                throw unavailable;
            }
            return unregister;
        }

        private static void apply(Window window, boolean fullscreen, int radius) {
            if (!fullscreen) {
                window.setBackgroundBlurRadius(radius);
                return;
            }
            WindowManager.LayoutParams attrs = window.getAttributes();
            if (radius > 0) attrs.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            else attrs.flags &= ~WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            attrs.setBlurBehindRadius(radius);
            window.setAttributes(attrs);
        }
    }
}
