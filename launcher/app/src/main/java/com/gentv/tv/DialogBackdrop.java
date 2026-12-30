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
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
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
    private static final int MAX_ACTIVE_CAPTURES = 2;
    private static final ArrayList<Capture> captures = new ArrayList<>();
    private static final DialogBlur.Workspace blurWorkspace = new DialogBlur.Workspace();
    private static int activeCaptures;
    private static boolean drainingCaptures;
    private static final ArrayList<WeakReference<TvDialog>> dialogs = new ArrayList<>();
    private static final WeakHashMap<View, Boolean> blurPanels = new WeakHashMap<>();
    private static final WeakHashMap<Window, Frame> recentSpotlights = new WeakHashMap<>();

    private final View panel;
    private final QuickSettingsGlass.GlassSurfaceDrawable surface;
    private final WeakReference<Window> source;
    private final WeakReference<Window> underlay;
    private final WeakReference<View> sourceView;
    private final WeakReference<View> sourceWatcher;
    private final WeakReference<View> underlayWatcher;
    private final SourceDetach sourceDetach = new SourceDetach(this);
    private final boolean spotlight;
    private final Consumer<Frame> display;
    private final DialogBlur.Snapshot<Frame> snapshot;
    private final DialogBlur.Attachment attachment = new DialogBlur.Attachment();
    private Window nativeWindow;
    private Runnable closeListener;
    private boolean closed;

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
        if (host == null || host.isFinishing() || host.isDestroyed()) return null;
        for (int i = dialogs.size() - 1; i >= 0; i--) {
            TvDialog dialog = dialogs.get(i).get();
            if (dialog == null) {
                dialogs.remove(i);
            } else if (dialog.host == host && dialog.isShowing()) {
                View decor = validDecor(dialog.getWindow());
                if (decor != null && decor.isShown()) return dialog.getWindow();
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

    static void invalidateRecent(Window window) { recentSpotlights.remove(window); }

    static void dismissFullscreen(Activity host) {
        invalidateRecent(host.getWindow());
        for (WeakReference<TvDialog> reference : new ArrayList<>(dialogs)) {
            TvDialog dialog = reference.get();
            if (dialog != null && dialog.host == host && dialog.hasFullscreenBackdrop()) dialog.dismiss();
        }
    }

    static DialogBackdrop spotlight(View panel, Window source, Consumer<Frame> display) {
        return new DialogBackdrop(panel, null, source, null, null, display, true, null);
    }

    static DialogBackdrop fullscreenPanel(View panel, Window source, Window desktop, Consumer<Frame> display) {
        return new DialogBackdrop(panel, null, source, null, null, display, true, desktop);
    }

    DialogBackdrop(View panel, QuickSettingsGlass.GlassSurfaceDrawable surface, Window source, View sourceView, Window target) {
        this(panel, surface, source, sourceView, target, surface::setFrame, false, null);
    }

    private DialogBackdrop(View panel, QuickSettingsGlass.GlassSurfaceDrawable surface, Window source,
                           View sourceView, Window target, Consumer<Frame> display, boolean spotlight, Window underlay) {
        this.panel = panel;
        this.surface = surface;
        this.source = new WeakReference<>(source);
        this.underlay = underlay == null ? null : new WeakReference<>(underlay);
        this.sourceView = sourceView == null ? null : new WeakReference<>(sourceView);
        this.spotlight = spotlight;
        this.display = display;
        snapshot = new DialogBlur.Snapshot<>(frame -> {
            if (!spotlight || frame == null) display.accept(frame);
            else showSpotlight(frame);
        }, frame -> frame.bitmap.recycle());
        View decor = sourceDecor();
        sourceWatcher = new WeakReference<>(decor);
        underlayWatcher = new WeakReference<>(validDecor(underlay));
        if (decor != null) decor.addOnAttachStateChangeListener(sourceDetach);
        View desktop = underlayWatcher.get();
        if (desktop != null) desktop.addOnAttachStateChangeListener(sourceDetach);
        // FullscreenBackdrop releases its capture when the layer is cleared or detached.
        if (spotlight) return;
        panel.addOnAttachStateChangeListener(this);
        Context context = panel.getContext();
        MotionPreferences preferences = MotionPreferences.get(context);
        boolean reduced = preferences.reducedMotion() || !preferences.systemAnimations();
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
        boolean animations = MotionPreferences.get(panel.getContext()).animations();
        if (!TileSpotlight.blurEnabled(Build.VERSION.SDK_INT, animations)) return;
        if (Build.VERSION.SDK_INT >= 31 && target != null && startNative(target)) return;
        startSpotlightSnapshot();
    }

    private void startSpotlightSnapshot() {
        View decor = sourceDecor();
        View desktop = underlayDecor();
        Window window = source.get();
        Frame recent = recentSpotlights.get(window);
        if (recent != null && decor != null && SystemClock.uptimeMillis() - recent.readyAt < SPOTLIGHT_REUSE_MS
                && recent.matchesSource(decor, desktop, underlay != null, true)) {
            showSpotlight(recent);
            return;
        }
        if (Build.VERSION.SDK_INT < 26 || decor == null) ((FullscreenBackdrop) panel).afterFirstDraw(this::capture);
        else capture();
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
            snapshot.clear();
            blurPanels.put(panel, true);
        } else if (spotlight) {
            blurPanels.remove(panel);
            startSpotlightSnapshot();
        } else {
            capture();
        }
    }

    static View validDecor(Window window) {
        if (window == null) return null;
        View decor = window.peekDecorView();
        Activity owner = activity(window.getContext());
        if (owner == null && decor != null) owner = activity(decor.getContext());
        return validView(decor, owner) ? decor : null;
    }

    private static boolean validView(View view, Activity owner) {
        return (owner == null || !owner.isFinishing() && !owner.isDestroyed())
                && view != null && view.getWindowToken() != null && view.getWidth() > 0 && view.getHeight() > 0;
    }

    private View sourceDecor() {
        if (sourceView == null) return validDecor(source.get());
        View view = sourceView.get();
        return view != null && validView(view, activity(view.getContext())) ? view : null;
    }

    private View underlayDecor() { return underlay == null ? null : validDecor(underlay.get()); }

    private void capture() {
        capture(true);
    }

    private void capture(boolean allowRetry) {
        if (closed) return;
        View decor = sourceDecor();
        View desktop = underlayDecor();
        if (decor == null || underlay != null && desktop == null) {
            close();
            return;
        }
        boolean pixelCopy = DialogBlur.usesPixelCopy(Build.VERSION.SDK_INT, sourceView == null);
        Capture request = new Capture(this, decor, desktop, pixelCopy);
        Receiver receiver = new Receiver(this, snapshot.begin(), allowRetry);
        for (Capture pending : captures) {
            if (pending.sameSource(request)) {
                pending.receivers.removeIf(old -> old.current() == null);
                pending.receivers.add(receiver);
                return;
            }
        }
        request.receivers.add(receiver);
        captures.add(request);
        startPendingCaptures();
    }

    private static void startPendingCaptures() {
        if (drainingCaptures) return;
        drainingCaptures = true;
        try {
            while (activeCaptures < MAX_ACTIVE_CAPTURES) {
                Capture next = null;
                for (Capture capture : captures) {
                    if (!capture.started) {
                        next = capture;
                        break;
                    }
                }
                if (next == null) return;
                next.started = true;
                activeCaptures++;
                next.start();
            }
        } finally {
            drainingCaptures = false;
        }
    }

    private static final class SourceDetach implements View.OnAttachStateChangeListener {
        private final WeakReference<DialogBackdrop> receiver;

        SourceDetach(DialogBackdrop receiver) { this.receiver = new WeakReference<>(receiver); }

        @Override public void onViewAttachedToWindow(View view) { }

        @Override public void onViewDetachedFromWindow(View view) {
            DialogBackdrop backdrop = receiver.get();
            if (backdrop != null) backdrop.close();
        }
    }

    private static final class Receiver {
        final WeakReference<DialogBackdrop> backdrop;
        final int ticket;
        final boolean allowRetry;

        Receiver(DialogBackdrop backdrop, int ticket, boolean allowRetry) {
            this.backdrop = new WeakReference<>(backdrop);
            this.ticket = ticket;
            this.allowRetry = allowRetry;
        }

        DialogBackdrop current() {
            DialogBackdrop next = backdrop.get();
            return next != null && next.snapshot.isCurrent(ticket) ? next : null;
        }
    }

    /** The two bitmaps of a composite capture travel together until the worker has applied blur. */
    private static final class Capture {
        final ArrayList<Receiver> receivers = new ArrayList<>();
        final WeakReference<View> decor, desktop;
        final WeakReference<Window> source, underlay;
        final IBinder sourceToken, desktopToken;
        final boolean pixelCopy, fullscreen;
        final int width, height, x, y, sample, radius;
        boolean started;

        Capture(DialogBackdrop backdrop, View decor, View desktop, boolean pixelCopy) {
            this.decor = new WeakReference<>(decor);
            this.desktop = desktop == null ? null : new WeakReference<>(desktop);
            source = new WeakReference<>(backdrop.source.get());
            underlay = backdrop.underlay == null ? null : new WeakReference<>(backdrop.underlay.get());
            sourceToken = decor.getWindowToken();
            desktopToken = desktop == null ? null : desktop.getWindowToken();
            this.pixelCopy = pixelCopy;
            fullscreen = backdrop.spotlight;
            width = decor.getWidth();
            height = decor.getHeight();
            int[] origin = new int[2];
            decor.getLocationOnScreen(origin);
            x = origin[0];
            y = origin[1];
            sample = backdrop.spotlight ? TileSpotlight.BLUR_SAMPLE : DialogBlur.SAMPLE;
            radius = backdrop.spotlight ? TileSpotlight.BLUR_RADIUS : DialogBlur.RADIUS;
        }

        boolean sameSource(Capture other) {
            View view = decor.get();
            return view != null && view == other.decor.get() && source.get() == other.source.get()
                    && sourceToken == other.sourceToken && desktopToken == other.desktopToken
                    && (desktop == null ? other.desktop == null : other.desktop != null && desktop.get() == other.desktop.get())
                    && pixelCopy == other.pixelCopy && fullscreen == other.fullscreen
                    && sample == other.sample && radius == other.radius
                    && width == other.width && height == other.height && x == other.x && y == other.y;
        }

        private DialogBackdrop current() {
            for (Receiver receiver : receivers) {
                DialogBackdrop backdrop = receiver.current();
                if (backdrop != null && valid(backdrop)) return backdrop;
            }
            return null;
        }

        private boolean valid(DialogBackdrop backdrop) {
            View view = backdrop.sourceDecor();
            if (view == null || view != decor.get() || view.getWindowToken() != sourceToken) return false;
            if (underlay == null) return true;
            View below = backdrop.underlayDecor();
            return below != null && desktop != null && below == desktop.get() && below.getWindowToken() == desktopToken;
        }

        void start() {
            DialogBackdrop backdrop = current();
            View view = backdrop == null ? null : backdrop.sourceDecor();
            if (view == null || blocksSnapshot(view, !pixelCopy, fullscreen)) {
                finish(null, false);
                return;
            }
            Frame frame;
            float limit = Math.min(1f, (float) MAX_EDGE / DialogBlur.sampleSize(Math.max(width, height), sample));
            try {
                frame = new Frame(Bitmap.createBitmap(Math.max(1, Math.round(DialogBlur.sampleSize(width, sample) * limit)),
                        Math.max(1, Math.round(DialogBlur.sampleSize(height, sample) * limit)), Bitmap.Config.ARGB_8888),
                        x, y, width, height);
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                finish(null, false);
                return;
            }
            copy(source.get(), frame, pixelCopy, ok -> copied(frame, ok, pixelCopy));
        }

        private void copied(Frame frame, boolean ok, boolean copyDesktop) {
            DialogBackdrop backdrop = current();
            View view = backdrop == null ? null : backdrop.sourceDecor();
            if (!acceptCopy(view, frame, ok, fullscreen)) {
                finish(frame, false);
                return;
            }
            if (underlay == null) {
                filter(frame, null);
                return;
            }
            View below = backdrop.underlayDecor();
            if (below == null || !frame.matches(below) || blocksSnapshot(below, !copyDesktop, fullscreen)) {
                finish(frame, false);
                return;
            }
            Frame base;
            try {
                base = new Frame(Bitmap.createBitmap(frame.bitmap.getWidth(), frame.bitmap.getHeight(), Bitmap.Config.ARGB_8888),
                        x, y, width, height);
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                finish(frame, false);
                return;
            }
            copy(underlay.get(), base, copyDesktop, copied -> {
                DialogBackdrop recipient = current();
                View home = recipient == null ? null : recipient.underlayDecor();
                if (!acceptCopy(home, base, copied, fullscreen)) {
                    base.bitmap.recycle();
                    finish(frame, false);
                    return;
                }
                base.underlaySoftware = base.software;
                base.software = frame.software;
                filter(base, frame.bitmap);
            });
        }

        private void filter(Frame frame, Bitmap overlay) {
            Runnable work = () -> {
                boolean ready = false;
                boolean empty = false;
                Bitmap bitmap = frame.bitmap;
                try {
                    if (overlay != null) new Canvas(bitmap).drawBitmap(overlay, 0f, 0f, null);
                    int w = bitmap.getWidth(), h = bitmap.getHeight();
                    int[] pixels = blurWorkspace.pixels(w * h);
                    bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
                    blurWorkspace.blur(pixels, w, h, radius);
                    empty = fullscreen && !hasVisiblePixels(pixels, w * h);
                    if (!empty) {
                        bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
                        ready = true;
                    }
                } catch (RuntimeException | OutOfMemoryError unavailable) {
                    Log.w("DialogBackdrop", "Could not blur backdrop", unavailable);
                } finally {
                    if (overlay != null) overlay.recycle();
                }
                boolean success = ready;
                boolean trySoftware = empty && (!frame.software || underlay != null && !frame.underlaySoftware);
                MAIN.post(() -> {
                    if (trySoftware) {
                        // Successful window copies can still be empty. Redraw the source and any underlay.
                        copied(frame, false, false);
                    } else {
                        finish(frame, success);
                    }
                });
            };
            try {
                WORKER.execute(work);
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                // The task may already be queued if the worker thread could not be created.
                WORKER.remove(work);
                if (overlay != null) overlay.recycle();
                finish(frame, false);
            }
        }

        private void finish(Frame frame, boolean success) {
            captures.remove(this);
            activeCaptures--;
            boolean published = false;
            if (success) {
                try {
                    frame.shader = new BitmapShader(frame.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                } catch (RuntimeException | OutOfMemoryError unavailable) {
                    success = false;
                }
            }
            if (success) {
                frame.sourceToken = sourceToken;
                frame.desktopToken = desktopToken;
            }
            for (Receiver receiver : receivers) {
                DialogBackdrop backdrop = receiver.current();
                if (backdrop == null) continue;
                if (!valid(backdrop)) {
                    backdrop.close();
                } else if (success && frame.matchesSource(backdrop.sourceDecor(), backdrop.underlayDecor(), underlay != null, fullscreen)) {
                    if (backdrop.spotlight) {
                        frame.readyAt = SystemClock.uptimeMillis();
                        recentSpotlights.put(source.get(), frame);
                    }
                    published = true;
                    backdrop.snapshot.finish(receiver.ticket, frame, true);
                } else if (fullscreen && pixelCopy && frame != null && receiver.allowRetry) {
                    // Showing the dialog can relayout the source while copying or filtering.
                    // Retry against the next frame without delaying the dialog or reviving a closed request.
                    backdrop.panel.postOnAnimation(() -> {
                        DialogBackdrop live = receiver.current();
                        if (live != null) live.capture(false);
                    });
                }
            }
            if (frame != null && !published) frame.bitmap.recycle();
            startPendingCaptures();
        }
    }

    private static boolean hasVisiblePixels(int[] pixels, int count) {
        for (int i = 0; i < count; i++) {
            if (Color.alpha(pixels[i]) != 0) return true;
        }
        return false;
    }

    private static void copy(Window window, Frame frame, boolean pixelCopy, CopyResult done) {
        if (pixelCopy && validDecor(window) != null) {
            try {
                Api26.copy(window, frame.bitmap, done);
                return;
            } catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) {
                // Try a software capture if it can include all visible layers.
            }
        }
        done.received(false);
    }

    private static boolean acceptCopy(View decor, Frame frame, boolean copied, boolean fullscreen) {
        return decor != null && frame.matches(decor)
                && (copied || !blocksSnapshot(decor, true, fullscreen) && drawSnapshot(decor, frame, fullscreen));
    }

    private static boolean legacyFullscreen(boolean fullscreen) {
        return fullscreen && Build.VERSION.SDK_INT < 26;
    }

    private static boolean drawSnapshot(View decor, Frame frame, boolean fullscreen) {
        frame.software = true;
        try {
            // Draw on the UI thread at thumbnail size; clear any partial PixelCopy first.
            Bitmap bitmap = frame.bitmap;
            bitmap.eraseColor(Color.TRANSPARENT);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale((float) bitmap.getWidth() / frame.width, (float) bitmap.getHeight() / frame.height);
            if (legacyFullscreen(fullscreen)) drawWithoutVideo(decor, canvas);
            else decor.draw(canvas);
        } catch (Throwable unavailable) {
            // A vendor view or a hardware-only bitmap can fail during a software draw.
            Log.w("DialogBackdrop", "Could not draw backdrop", unavailable);
            return false;
        }
        return true;
    }

    /**
     * Split only the ancestors of live surfaces. Hiding a SurfaceView can tear down its decoder,
     * and drawing it normally can punch a transparent hole through the wallpaper. Let Android
     * draw intact subtrees (including the Dock and the entire control panel) as usual.
     */
    private static void drawWithoutVideo(View view, Canvas canvas) {
        if (view instanceof TextureView || view instanceof SurfaceView) {
            Activity owner = activity(view.getContext());
            if (owner instanceof MainActivity) ((MainActivity) owner).drawDialogWallpaper(view, canvas);
            return;
        }
        if (!containsVideo(view, true, true)) {
            canvas.translate(-view.getScrollX(), -view.getScrollY());
            view.draw(canvas);
            return;
        }
        ViewGroup group = (ViewGroup) view;
        Drawable background = group.getBackground();
        if (background != null) {
            Rect bounds = background.copyBounds();
            try {
                background.setBounds(0, 0, group.getWidth(), group.getHeight());
                background.draw(canvas);
            } finally {
                background.setBounds(bounds);
            }
        }
        // Use the framework defaults on releases without the corresponding getters.
        if (Build.VERSION.SDK_INT < 21 || group.getClipToPadding()) {
            canvas.clipRect(group.getPaddingLeft(), group.getPaddingTop(),
                    group.getWidth() - group.getPaddingRight(), group.getHeight() - group.getPaddingBottom());
        }
        boolean clipChildren = Build.VERSION.SDK_INT < 18 || group.getClipChildren();
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            float alpha = child.getAlpha();
            if (alpha == 0f) continue;
            int saved = canvas.save();
            canvas.translate(child.getLeft() - group.getScrollX(), child.getTop() - group.getScrollY());
            canvas.concat(child.getMatrix());
            if (clipChildren) canvas.clipRect(0, 0, child.getWidth(), child.getHeight());
            if (alpha < 1f) canvas.saveLayerAlpha(null, Math.round(255 * alpha), Canvas.ALL_SAVE_FLAG);
            drawWithoutVideo(child, canvas);
            canvas.restoreToCount(saved);
        }
    }

    private static boolean blocksSnapshot(View view, boolean software, boolean fullscreen) {
        // Use the same policy at capture, publication and recent-frame reuse for both windows.
        return !legacyFullscreen(fullscreen) && containsVideo(view, software, !fullscreen);
    }

    private static boolean containsVideo(View view, boolean textures, boolean surfaces) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f) return false;
        // A SurfaceView is a separate surface. Its presence must not discard the fullscreen window's UI.
        if (view instanceof SurfaceView) return surfaces;
        if (view instanceof TextureView) return textures;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsVideo(group.getChildAt(i), textures, surfaces)) return true;
            }
        }
        return false;
    }

    void onClose(Runnable listener) {
        if (closed) listener.run();
        else closeListener = listener;
    }

    void close() {
        if (closed) return;
        closed = true;
        nativeWindow = null;
        attachment.release();
        View decor = sourceWatcher.get();
        if (decor != null) decor.removeOnAttachStateChangeListener(sourceDetach);
        View desktop = underlayWatcher.get();
        if (desktop != null) desktop.removeOnAttachStateChangeListener(sourceDetach);
        source.clear();
        if (underlay != null) underlay.clear();
        if (sourceView != null) sourceView.clear();
        blurPanels.remove(panel);
        // A displayed bitmap may still be referenced by a hardware display list. Release references here.
        snapshot.close();
        captures.removeIf(capture -> {
            capture.receivers.removeIf(receiver -> receiver.current() == null);
            return !capture.started && capture.receivers.isEmpty();
        });
        if (!spotlight) panel.removeOnAttachStateChangeListener(this);
        Runnable listener = closeListener;
        closeListener = null;
        if (listener != null) listener.run();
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
        IBinder sourceToken, desktopToken;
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

        boolean matchesSource(View decor, View desktop, boolean composite, boolean fullscreen) {
            return decor != null && sourceToken == decor.getWindowToken() && matches(decor)
                    && !blocksSnapshot(decor, software, fullscreen)
                    && (composite ? desktop != null && desktopToken == desktop.getWindowToken()
                            && matches(desktop) && !blocksSnapshot(desktop, underlaySoftware, fullscreen) : desktopToken == null);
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
