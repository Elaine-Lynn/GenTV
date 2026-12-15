package com.gentv.tv;

import android.graphics.Bitmap;
import android.widget.FrameLayout;

/**
 * The "current wallpaper" screensaver shown from its settings page. On Home that screensaver is Home itself with its
 * icons faded out; from another page the same picture and clock are drawn here. A motion wallpaper shows its still.
 */
public final class WallpaperScreensaverActivity extends ScreensaverActivity {
    private static final long ENTER_MS = 600;
    private ScreensaverPictureView scene;
    private final Runnable minuteTick = new Runnable() {
        @Override public void run() {
            scene.invalidate();
            scene.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000);
        }
    };

    @Override void createScene(FrameLayout root) {
        scene = new ScreensaverPictureView(this, "");
        scene.setAlpha(0f);
        root.addView(scene, new FrameLayout.LayoutParams(-1, -1));
        android.util.DisplayMetrics screen = getResources().getDisplayMetrics();
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            Bitmap picture = null;
            try {
                picture = WallpaperThumbnail.picture(app, screen.widthPixels, screen.heightPixels);
            } catch (OutOfMemoryError low) {
                android.util.Log.w("GenTV.Wallpaper", "No memory for the wallpaper preview", low);
            }
            Bitmap ready = picture;
            runOnUiThread(() -> enter(ready));
        }, "wallpaper-preview").start();
    }

    private void enter(Bitmap picture) {
        if (isFinishing()) return;
        if (picture == null) { finish(); return; }
        scene.show(ScreensaverLook.WALLPAPER, picture, false);
        if (CompatApi.animatorsEnabled()) scene.animate().alpha(1f).setDuration(ENTER_MS).start();
        else scene.setAlpha(1f);
    }

    @Override void startScene() { scene.post(minuteTick); }
    @Override void pauseScene() { scene.removeCallbacks(minuteTick); }

    @Override protected void onDestroy() {
        scene.release();
        super.onDestroy();
    }
}
