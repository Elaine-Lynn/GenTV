package com.gentv.tv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

/**
 * Holds Home's last frame on screen while Home rebuilds itself (MainActivity.rebuildHome). Android removes the old
 * window before the rebuilt one draws; on a slow TV that gap showed as black for most of a second. This translucent
 * page shows the copied frame over Home, Home rebuilds behind it, and the rebuilt Home closes it once it has drawn
 * the same frame under its own cover (MainActivity.coverRebuild), so nothing changes on screen.
 */
public final class RebuildCurtain extends Activity {
    private static final long MAX_MS = 4000;
    private static Bitmap frame;
    private static Runnable onShown;
    private static RebuildCurtain showing;

    /** Puts the curtain up with frame; shown runs once it is on screen. False when it could not be started. */
    static boolean show(Activity home, Bitmap frame, Runnable shown) {
        RebuildCurtain.frame = frame;
        onShown = shown;
        try {
            home.startActivity(new Intent(home, RebuildCurtain.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
            home.overridePendingTransition(0, 0);
            return true;
        } catch (RuntimeException refused) {
            RebuildCurtain.frame = null;
            onShown = null;
            return false;
        }
    }

    /** The rebuilt Home has drawn: the curtain goes, with no transition. */
    static void dismiss() {
        frame = null;
        onShown = null;
        if (showing != null) showing.close();
    }

    @Override
    protected void onCreate(Bundle state) {
        CompatApi.releaseOrientation(this);
        super.onCreate(state);
        Bitmap shown = frame;
        if (shown == null || shown.isRecycled() || state != null) {
            close();
            return;
        }
        showing = this;
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setImageBitmap(shown);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setContentView(image);
        View decor = getWindow().getDecorView();
        decor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                decor.getViewTreeObserver().removeOnPreDrawListener(this);
                // After this frame is on screen: only then may Home take its own window down.
                decor.post(() -> {
                    Runnable next = onShown;
                    onShown = null;
                    if (next != null) next.run();
                });
                return true;
            }
        });
        // Home never came back (it failed to start): don't leave a still picture over the TV.
        decor.postDelayed(this::close, MAX_MS);
    }

    private void close() {
        if (showing == this) showing = null;
        if (!isFinishing()) {
            finish();
            overridePendingTransition(0, 0);
        }
    }

    @Override
    protected void onDestroy() {
        if (showing == this) showing = null;
        super.onDestroy();
    }
}
