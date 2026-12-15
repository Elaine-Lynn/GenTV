package com.gentv.tv;

import android.content.SharedPreferences;
import android.widget.FrameLayout;

/** Home's flip clock screensaver, in the chosen design and brightness, faded in over Home. Works offline. */
public final class FlipClockActivity extends ScreensaverActivity {
    /** A design to show instead of the chosen one, for a preview from the settings. */
    static final String EXTRA_STYLE = "style";
    private static final long ENTER_MS = 600;
    private FlipClockView clock;
    private boolean entered, resumed;

    @Override void createScene(FrameLayout root) {
        SharedPreferences settings = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        String preview = getIntent().getStringExtra(EXTRA_STYLE);
        clock = new FlipClockView(this, FlipClockStyle.of(preview != null ? preview
                : settings.getString(FlipClockStyle.STYLE_KEY, "")),
                settings.getInt(FlipClockStyle.BRIGHTNESS_KEY, 0), new FlipClockView.Listener() {
            @Override public void onClockReady() { enter(); }
            @Override public void onClockFailed() { finish(); }
        });
        clock.setAlpha(0f);
        root.addView(clock, new FrameLayout.LayoutParams(-1, -1));
    }

    /** Home stays on screen until the clock is drawn. The first flip waits for the fade to end. */
    private void enter() {
        if (isFinishing()) return;
        Runnable shown = () -> {
            entered = true;
            if (resumed) clock.start();
        };
        if (CompatApi.animatorsEnabled()) clock.animate().alpha(1f).setDuration(ENTER_MS).withEndAction(shown).start();
        else { clock.setAlpha(1f); shown.run(); }
    }

    @Override void startScene() {
        resumed = true;
        if (entered) clock.start();
    }

    @Override void pauseScene() {
        resumed = false;
        clock.stop();
    }

    @Override protected void onDestroy() {
        clock.release();
        super.onDestroy();
    }
}
