package com.gentv.tv;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * A screensaver Home opens over itself: full screen, left by any key or touch with a quick fade back to Home.
 * The wake gesture is consumed, never forwarded to the desktop. What it shows is up to the subclass.
 */
abstract class ScreensaverActivity extends Activity {
    private FrameLayout content;
    private static final long EXIT_MS = 250;
    /** Keys older than this are stale by the time Home has focus, and are dropped rather than replayed. */
    private static final long KEY_HANDOVER_MS = 1500;
    private static final List<KeyEvent> KEYS_FOR_HOME = new ArrayList<>();
    private boolean paused;
    private boolean leaving;
    private boolean exitFaded;
    private boolean wakeKeyHeld;
    private int wakeKey = KeyEvent.KEYCODE_UNKNOWN;

    /** Adds the scene to the full-screen root. Called once, from onCreate. */
    abstract void createScene(FrameLayout root);
    abstract void startScene();
    /** The screensaver is being left: hold the last picture still while it fades. May be called more than once. */
    abstract void pauseScene();

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        CompatApi.releaseOrientation(this);
        super.onCreate(state);
        KEYS_FOR_HOME.clear();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        FrameLayout root = new FrameLayout(this);
        content = root;
        createScene(root);
        setContentView(root);
    }

    @Override protected void onResume() { super.onResume(); paused = false; startScene(); }
    @Override protected void onPause() {
        paused = true;
        pauseScene();
        super.onPause();
        finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (!leaving) {
            // The waking key is consumed in full, repeats included, so Back cannot immediately reopen the saver.
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                wakeKey = key;
                wakeKeyHeld = true;
            }
            beginExit();
            return true;
        }
        if (key == wakeKey) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                wakeKeyHeld = false;
                wakeKey = KeyEvent.KEYCODE_UNKNOWN;
                if (exitFaded) finishWithoutAnimation();
            }
            return true;
        }
        // Any other key while the saver fades belongs to Home: hand it over and stop waiting for the fade.
        if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE) queueForHome(event);
        if (event.getAction() == KeyEvent.ACTION_DOWN) finishWithoutAnimation();
        return true;
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) beginExit();
        return true;
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) { beginExit(); return true; }
    @Override public void onBackPressed() { beginExit(); }

    static void enterTransition(Activity activity) {
        // The entry snapshot already matches Home. Fading both windows would dim it twice.
        activity.overridePendingTransition(0, 0);
    }

    /** Keys pressed while the saver was leaving, for Home to act on once it has focus again. */
    static List<KeyEvent> takeKeysForHome() {
        long now = SystemClock.uptimeMillis();
        List<KeyEvent> keys = new ArrayList<>();
        for (KeyEvent key : KEYS_FOR_HOME) {
            if (now - key.getEventTime() <= KEY_HANDOVER_MS) keys.add(key);
        }
        KEYS_FOR_HOME.clear();
        return keys;
    }

    private static void queueForHome(KeyEvent event) {
        KEYS_FOR_HOME.add(new KeyEvent(event));
    }

    @Override public void finish() {
        if (paused) finishWithoutAnimation();
        else beginExit();
    }

    /** Starts on the first press: Home is back in a quarter second, and decelerates so the first frame moves. */
    private void beginExit() {
        if (leaving || isFinishing()) return;
        leaving = true;
        pauseScene();
        if (!CompatApi.animatorsEnabled()) {
            exitFaded = true;
            if (!wakeKeyHeld) finishWithoutAnimation();
            return;
        }
        // Only fade our content over Home. Animating the window-managed decor's hardware layer can
        // repeatedly reset its opacity on TV renderers, producing several dark flashes on one exit.
        content.animate().alpha(0f).setDuration(EXIT_MS).setInterpolator(new DecelerateInterpolator(1.5f))
                .withEndAction(() -> {
                    exitFaded = true;
                    // Wait for a still-held waking key, so its release does not reach Home.
                    if (!wakeKeyHeld) finishWithoutAnimation();
                }).start();
    }

    private void finishWithoutAnimation() {
        if (isFinishing()) return;
        content.animate().cancel();
        super.finish();
        overridePendingTransition(0, 0);
    }
}
