package com.gentv.tv;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Property;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.Animation;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.SeekBar;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.leanback.widget.BaseGridView;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Observes window dispatch and adds a short directional offset when D-pad navigation reaches an edge. */
final class FocusBoundaryMotion {
    static final int PUSH_MS = 55;
    static final int RETURN_MS = 135;
    static final int COOLDOWN_MS = 280;
    private static final float HORIZONTAL_DP = 3f;
    private static final float VERTICAL_DP = 2.5f;

    /** Explicit boundaries report to the observer for the key currently on the UI dispatch stack. */
    private static final ThreadLocal<Attempt> DISPATCHING = new ThreadLocal<>();

    private FocusBoundaryMotion() { }

    static boolean enabled(boolean animations, boolean reducedMotion, boolean systemAnimations) {
        return Motion.animateHome(animations, reducedMotion) && systemAnimations;
    }

    static float xDp(int key) {
        if (key == KeyEvent.KEYCODE_DPAD_LEFT) return -HORIZONTAL_DP;
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT) return HORIZONTAL_DP;
        return 0f;
    }

    static float yDp(int key) {
        if (key == KeyEvent.KEYCODE_DPAD_UP) return -VERTICAL_DP;
        if (key == KeyEvent.KEYCODE_DPAD_DOWN) return VERTICAL_DP;
        return 0f;
    }

    static boolean observesDirection(int action, boolean canceled, boolean unmodified, int key) {
        return action == KeyEvent.ACTION_DOWN && !canceled && unmodified && (xDp(key) != 0f || yDp(key) != 0f);
    }

    static boolean confirmsBoundary(boolean stable, boolean explicit, BooleanSupplier hasScrollRoom,
                                    BooleanSupplier imeVisible) {
        return stable && (explicit || !hasScrollRoom.getAsBoolean()) && !imeVisible.getAsBoolean();
    }

    static boolean atBoundary() {
        Attempt attempt = DISPATCHING.get();
        if (attempt != null) attempt.explicit = true;
        return true;
    }

    static void skip() {
        Attempt attempt = DISPATCHING.get();
        if (attempt != null) attempt.stop();
    }

    static void install(Window window, Context context) {
        if (window == null) return;
        Window.Callback original = window.getCallback();
        if (original != null && !(original instanceof FocusBoundaryWindowCallback)) {
            window.setCallback(new FocusBoundaryWindowCallback(original, window, context));
        }
    }

    static void clear(Window window) {
        if (window != null && window.getCallback() instanceof FocusBoundaryWindowCallback)
            ((FocusBoundaryWindowCallback) window.getCallback()).clear();
    }

    static void pair(RecyclerView list, GlassView glass) {
        list.setTag(R.id.focus_boundary_glass, glass);
    }

    static void clear(View view) {
        Translation translation = translation(view);
        if (translation != null && translation.owner != null) translation.owner.stop();
    }

    /** Owned base translations are read independently of any active boundary offset. */
    static float baseX(View view) {
        Translation translation = translation(view);
        return translation == null ? view.getTranslationX() : translation.x.base(view.getTranslationX());
    }

    static float baseY(View view) {
        Translation translation = translation(view);
        return translation == null ? view.getTranslationY() : translation.y.base(view.getTranslationY());
    }

    static void setBaseX(View view, float x) {
        Translation translation = translation(view);
        view.setTranslationX(translation == null ? x : translation.x.setBase(x));
    }

    static void setBaseY(View view, float y) {
        Translation translation = translation(view);
        view.setTranslationY(translation == null ? y : translation.y.setBase(y));
    }

    static final class BaseTranslation {
        static final Property<View, Float> Y = new Property<View, Float>(Float.class, "boundaryBaseY") {
            @Override public Float get(View view) { return baseY(view); }
            @Override public void set(View view, Float y) { setBaseY(view, y); }
        };
    }

    private static final class Curves {
        static final DecelerateInterpolator PUSH = new DecelerateInterpolator(1.5f);
        static final AccelerateDecelerateInterpolator RETURN = new AccelerateDecelerateInterpolator();
        static final LinearInterpolator TIME = new LinearInterpolator();
    }

    private static Translation translation(View view) {
        return (Translation) view.getTag(R.id.focus_boundary_translation);
    }

    static final class Presses {
        // A device can only hold one press of a given direction at a time.
        private final Map<Long, Long> fired = new HashMap<>();
        private long nextAllowed;

        boolean start(int deviceId, int key, long downTime, long now) {
            long slot = ((long) deviceId << 32) | (key & 0xffffffffL);
            Long previous = fired.get(slot);
            if (now < nextAllowed || previous != null && previous == downTime) return false;
            fired.put(slot, downTime);
            nextAllowed = now + COOLDOWN_MS;
            return true;
        }
    }

    static final class Axis {
        private float base;
        private float offset;
        private float written;

        float base(float current) {
            // Another animation may write directly to this property on a generic control.
            return offset != 0f && current == written ? base : current;
        }

        float setBase(float value) {
            base = value;
            return written = value + offset;
        }

        float setOffset(float current, float value) {
            float previousBase = base(current);
            offset = value;
            return setBase(previousBase);
        }
    }

    private static final class Translation {
        final Axis x = new Axis();
        final Axis y = new Axis();
        Attempt owner;
    }

    private static final class Target {
        final View view;
        final Translation translation;
        final float[] vector;

        Target(View view, Attempt owner, float x, float y) {
            this.view = view;
            translation = new Translation();
            translation.owner = owner;
            view.setTag(R.id.focus_boundary_translation, translation);
            vector = new float[]{x, y};
            // Translation properties live in parent coordinates. Undo ancestor scale/rotation for a screen delta.
            Matrix toScreen = new Matrix();
            for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent())
                toScreen.postConcat(((View) parent).getMatrix());
            Matrix inverse = new Matrix();
            if (toScreen.invert(inverse)) inverse.mapVectors(vector);
        }

        void fraction(float value) {
            view.setTranslationX(translation.x.setOffset(view.getTranslationX(), vector[0] * value));
            view.setTranslationY(translation.y.setOffset(view.getTranslationY(), vector[1] * value));
        }

        void clear() {
            fraction(0f);
            view.setTag(R.id.focus_boundary_translation, null);
        }
    }

    interface Dispatch {
        boolean key(KeyEvent event);
    }

    static final class Observer {
        private final View root;
        private final Context context;
        private final Activity activity;
        private SharedPreferences settings;
        private final Presses presses = new Presses();
        private long settingsRevision = Long.MIN_VALUE;
        private int desktopRevision = Integer.MIN_VALUE;
        private boolean animations;
        private boolean reducedMotion;
        private Attempt current;

        Observer(View root, Context context) {
            this.root = root;
            this.context = context;
            activity = activityOf(context);
        }

        boolean dispatch(KeyEvent event, Dispatch original) {
            Attempt attempt = begin(event);
            Attempt previous = DISPATCHING.get();
            DISPATCHING.set(attempt);
            boolean handled;
            try {
                handled = original.key(event);
            } catch (RuntimeException | Error failure) {
                if (attempt != null) attempt.stop();
                throw failure;
            } finally {
                if (previous == null) DISPATCHING.remove();
                else DISPATCHING.set(previous);
            }
            if (attempt != null && current == attempt) {
                if (attempt.explicit || !handled) root.postOnAnimation(attempt::verify);
                else attempt.stop();
            }
            return handled;
        }

        void clear() {
            if (current != null) current.stop();
        }

        private Attempt begin(KeyEvent event) {
            if (!observesDirection(event.getAction(), event.isCanceled(), event.hasNoModifiers(), event.getKeyCode()))
                return null;
            if (current != null && current.animator != null) return null;
            clear();
            View focus = root.findFocus();
            if (focus == null || !windowReady() || !motionEnabled() || imeVisible(focus, false)) return null;
            Attempt attempt = new Attempt(this, focus, event);
            if (!attempt.stable()) return null;
            current = attempt;
            attempt.observe();
            return attempt;
        }

        private boolean motionEnabled() {
            if (settings == null) settings = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
            long revision = settings.getLong(Config.SETTINGS_REVISION_KEY, 0);
            int desktop = DesktopStore.revision(context);
            if (settingsRevision != revision || desktopRevision != desktop) {
                Config cfg = Config.load(context);
                animations = cfg.animations;
                reducedMotion = cfg.reducedMotion;
                settingsRevision = revision;
                desktopRevision = desktop;
            }
            return enabled(animations, reducedMotion, CompatApi.animatorsEnabled(context));
        }

        private boolean windowReady() {
            return root.hasWindowFocus() && root.getWindowToken() != null && !RemoteKeyCapture.active()
                    && !(activity instanceof ScreensaverActivity) && !(activity instanceof ClockActivity)
                    && (activity == null || !activity.isFinishing() && !activity.isDestroyed())
                    && (!(activity instanceof MainActivity) || ((MainActivity) activity).focusBoundaryReady());
        }
    }

    private static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        return null;
    }

    private static boolean imeVisible(View view, boolean allowDisplayFrame) {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(view);
        if (insets != null) return insets.isVisible(WindowInsetsCompat.Type.ime());
        // On older Android this asks the window manager synchronously. Only verify a surviving edge candidate.
        if (!allowDisplayFrame) return false;
        Rect visible = new Rect();
        view.getWindowVisibleDisplayFrame(visible);
        return visible.bottom > 0 && view.getResources().getDisplayMetrics().heightPixels - visible.bottom
                > 96 * view.getResources().getDisplayMetrics().density;
    }

    /** One sample is kept through dispatch, the following frame and, if started, the pulse. */
    private static final class Attempt {
        final Observer observer;
        final View focus;
        final android.os.IBinder token;
        final int key;
        final int device;
        final long downTime;
        final List<Viewport> viewports = new ArrayList<>();
        final ViewTreeObserver tree;
        final ViewTreeObserver.OnGlobalFocusChangeListener focusChanges = (oldFocus, newFocus) -> stop();
        final ViewTreeObserver.OnScrollChangedListener scrollChanges = this::checkScroll;
        final RecyclerView.OnScrollListener recyclerChanges = new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(@NonNull RecyclerView view, int state) {
                if (state != RecyclerView.SCROLL_STATE_IDLE) stop();
            }

            @Override public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                if (dx != 0 || dy != 0) stop();
            }
        };
        final View.OnAttachStateChangeListener attachment = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) { stop(); }
        };
        boolean explicit;
        ValueAnimator animator;
        Target card;
        Target glass;

        Attempt(Observer observer, View focus, KeyEvent event) {
            this.observer = observer;
            this.focus = focus;
            key = event.getKeyCode();
            device = event.getDeviceId();
            downTime = event.getDownTime();
            token = focus.getWindowToken();
            tree = observer.root.getViewTreeObserver();
            for (View view = focus; view != null; view = parent(view)) {
                if (view instanceof RecyclerView || view instanceof AdapterView
                        || view instanceof ScrollView || view instanceof HorizontalScrollView)
                    viewports.add(new Viewport(view, focus));
                if (view == observer.root) break;
            }
        }

        boolean stable() {
            if (!observer.windowReady() || token == null || focus.getWindowToken() != token
                    || observer.root.findFocus() != focus || !focus.isShown()) return false;
            for (View view = focus; view != null; view = parent(view)) {
                if (view instanceof EditText || view instanceof SeekBar
                        || view instanceof ExtensionDetail && yDp(key) != 0f) return false;
                Animation transition = view.getAnimation();
                if (transition != null && !transition.hasEnded()) return false;
                if (view == observer.root) break;
            }
            for (Viewport viewport : viewports) if (!viewport.stable(focus)) return false;
            return true;
        }

        private boolean hasScrollRoom() {
            for (Viewport viewport : viewports) if (viewport.hasScrollRoom(key)) return true;
            return false;
        }

        void observe() {
            tree.addOnGlobalFocusChangeListener(focusChanges);
            tree.addOnScrollChangedListener(scrollChanges);
            focus.addOnAttachStateChangeListener(attachment);
            for (Viewport viewport : viewports) {
                if (viewport.view instanceof RecyclerView)
                    ((RecyclerView) viewport.view).addOnScrollListener(recyclerChanges);
            }
        }

        private void checkScroll() {
            if (!stable()) stop();
        }

        void verify() {
            if (observer.current != this) return;
            if (!confirmsBoundary(stable() && observer.motionEnabled(), explicit, this::hasScrollRoom,
                    () -> imeVisible(focus, true))
                    || !observer.presses.start(device, key, downTime, SystemClock.uptimeMillis())) {
                stop();
                return;
            }
            float density = focus.getResources().getDisplayMetrics().density;
            float x = xDp(key) * density;
            float y = yDp(key) * density;
            card = new Target(focus, this, x, y);
            for (Viewport viewport : viewports) {
                View linkedGlass = (View) viewport.view.getTag(R.id.focus_boundary_glass);
                if (linkedGlass != null && linkedGlass.isShown() && linkedGlass.getWindowToken() == token) {
                    glass = new Target(linkedGlass, this, x, y);
                    break;
                }
            }
            animator = ValueAnimator.ofFloat(0f, PUSH_MS + RETURN_MS);
            animator.setInterpolator(Curves.TIME);
            animator.setDuration(PUSH_MS + RETURN_MS);
            animator.addUpdateListener(animation -> {
                if (!stable()) {
                    stop();
                    return;
                }
                float elapsed = (float) animation.getAnimatedValue();
                float amount = elapsed <= PUSH_MS ? Curves.PUSH.getInterpolation(elapsed / PUSH_MS)
                        : 1f - Curves.RETURN.getInterpolation((elapsed - PUSH_MS) / RETURN_MS);
                card.fraction(amount);
                if (glass != null) glass.fraction(amount);
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) { stop(); }
            });
            android.util.Log.d("GenTV.FocusBoundary", "Pulse "
                    + (observer.activity == null ? "window" : observer.activity.getClass().getSimpleName())
                    + " " + KeyEvent.keyCodeToString(key) + (glass == null ? "" : " paired"));
            animator.start();
        }

        void stop() {
            if (observer.current != this) return;
            observer.current = null;
            if (animator != null) animator.cancel();
            if (card != null) card.clear();
            if (glass != null) glass.clear();
            if (tree.isAlive()) {
                tree.removeOnGlobalFocusChangeListener(focusChanges);
                tree.removeOnScrollChangedListener(scrollChanges);
            }
            focus.removeOnAttachStateChangeListener(attachment);
            for (Viewport viewport : viewports) {
                if (viewport.view instanceof RecyclerView)
                    ((RecyclerView) viewport.view).removeOnScrollListener(recyclerChanges);
            }
        }
    }

    private static View parent(View view) {
        return view.getParent() instanceof View ? (View) view.getParent() : null;
    }

    private static final class Viewport {
        final View view;
        final int x;
        final int y;
        final int selected;
        final int position;
        final int childStart;

        Viewport(View view, View focus) {
            this.view = view;
            x = view.getScrollX();
            y = view.getScrollY();
            selected = selected();
            position = position(focus);
            childStart = childStart();
        }

        boolean stable(View focus) {
            if (view.getScrollX() != x || view.getScrollY() != y
                    || selected() != selected || position(focus) != position || childStart() != childStart) return false;
            if (view instanceof RecyclerView) {
                RecyclerView list = (RecyclerView) view;
                return list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE && !list.isComputingLayout()
                        && !list.isLayoutRequested() && !list.hasPendingAdapterUpdates()
                        && (!(list instanceof BaseGridView) || position < 0 || selected == position);
            }
            return true;
        }

        boolean hasScrollRoom(int key) {
            if (view instanceof ScrollView && yDp(key) != 0f)
                return view.canScrollVertically(key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
            if (view instanceof HorizontalScrollView && xDp(key) != 0f)
                return view.canScrollHorizontally(key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            return false;
        }

        private int selected() {
            if (view instanceof BaseGridView) return ((BaseGridView) view).getSelectedPosition();
            if (view instanceof AdapterView) return ((AdapterView<?>) view).getSelectedItemPosition();
            return -1;
        }

        private int position(View focus) {
            if (view instanceof RecyclerView) {
                RecyclerView list = (RecyclerView) view;
                View item = list.findContainingItemView(focus);
                return item == null ? RecyclerView.NO_POSITION : list.getChildAdapterPosition(item);
            }
            if (view instanceof AdapterView) return ((AdapterView<?>) view).getFirstVisiblePosition();
            return -1;
        }

        private int childStart() {
            if (view instanceof AbsListView) {
                View first = ((AbsListView) view).getChildAt(0);
                if (first != null) return first.getTop();
            }
            return 0;
        }
    }
}
