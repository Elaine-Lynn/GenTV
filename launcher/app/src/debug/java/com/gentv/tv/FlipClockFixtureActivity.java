package com.gentv.tv;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;

import java.util.Calendar;

/**
 * Debug only: a flip clock frozen at a moment of the design hand-off, for pixel comparison.
 * am start -n com.gentv.tv/.FlipClockFixtureActivity --ei case 1 [--ei ms 300] [--es to 00:00:00]
 * --ez play true runs the change of minute at real speed, from two seconds before it.
 * Without ms the still picture is shown; to replaces the hand-off's time; --ei dim 0..3 sets the brightness step.
 */
public final class FlipClockFixtureActivity extends Activity {
    private static final String[] STILL = {"09:41:21", "14:28:10", "16:35:38", "09:41:21"};
    private static final String[] FLIP = {"09:41:00", "13:00:00", "20:00:00", "09:41:00"};
    private FlipClockView clock;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        int fixture = Math.max(0, Math.min(3, getIntent().getIntExtra("case", 1) - 1)), ms = getIntent().getIntExtra("ms", -1);
        String to = getIntent().getStringExtra("to");
        boolean play = getIntent().getBooleanExtra("play", false);
        long end = at(to != null ? to : ms < 0 && !play ? STILL[fixture] : FLIP[fixture]);
        clock = new FlipClockView(this, FlipClockStyle.values()[fixture], getIntent().getIntExtra("dim", 0), new FlipClockView.Listener() {
            @Override public void onClockReady() {
                if (play) play(end - 2000);
                else if (ms < 0) clock.freeze(end, end);
                else clock.freeze(end - 1000, end + ms);
                android.util.Log.i("FlipClockFixture", "ready " + (fixture + 1) + " " + ms);
            }
            @Override public void onClockFailed() { throw new IllegalStateException("Out of memory"); }
        });
        setContentView(clock);
    }

    private void play(long from) {
        clock.freeze(from, from);
        clock.postDelayed(new Runnable() {
            private final long began = android.os.SystemClock.uptimeMillis() + 1500;
            private long shown = from;
            @Override public void run() {
                long now = from + android.os.SystemClock.uptimeMillis() - began;
                clock.freeze(shown, now);
                shown = now;
                if (now < from + 5000) clock.postOnAnimation(this);
            }
        }, 1500);
    }

    private static long at(String time) {
        String[] parts = time.split(":");
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(2026, Calendar.DECEMBER, 15, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        return calendar.getTimeInMillis();
    }

    @Override protected void onDestroy() {
        clock.release();
        super.onDestroy();
    }
}
