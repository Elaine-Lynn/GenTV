package com.gentv.tv;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Home's aerial screensaver: full-screen videos with the time and place shown briefly on entry. */
public final class AerialScreensaverActivity extends ScreensaverActivity {
    private AerialPlayer player;
    private ScreensaverInfo info;
    private static android.graphics.Bitmap entryFrame;

    static void setEntryFrame(android.graphics.Bitmap frame) { entryFrame = frame; }

    @Override void createScene(FrameLayout root) {
        ImageView fallback = new ImageView(this);
        fallback.setScaleType(ImageView.ScaleType.CENTER_CROP);
        // Hold the actual desktop frame until the first aerial frame can fade over it.
        fallback.setImageBitmap(entryFrame);
        entryFrame = null;
        fallback.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
        player = new AerialPlayer(this, root, fallback);
        info = new ScreensaverInfo(this);
        root.addView(info, new FrameLayout.LayoutParams(-1, -1));
        player.setListener(info);
    }

    @Override void startScene() { player.start(); }
    @Override void pauseScene() { player.pause(); }
    @Override protected void onPause() { info.stop(); super.onPause(); }
    // onStop can precede the window animation's final frame. Keep the paused video
    // surface intact until destruction instead of replacing it with the entry image.
    @Override protected void onDestroy() { player.close(); super.onDestroy(); }
}
