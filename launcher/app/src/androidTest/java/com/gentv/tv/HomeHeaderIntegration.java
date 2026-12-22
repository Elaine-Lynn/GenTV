package com.gentv.tv;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import androidx.recyclerview.widget.RecyclerView;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Isolated emulator checks: a toolbar outside Home's root, and the guard state written while an app opens. */
public final class HomeHeaderIntegration extends Instrumentation {
    private int checks;
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }
    private void main(Runnable action) {
        Throwable[] failure = {null};
        runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw new AssertionError(failure[0]);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int status = 0;
        MainActivity home = null;
        try {
            check(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"),
                    "emulator only");
            check(getTargetContext().getPackageName().endsWith(".umengqa"), "isolated test package only");
            MainActivity current = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            home = current;
            checkToolbarOutsideRoot(current);
            checkGuardStateWhileLeaving(current);
            status = -1;
            result.putString("result", "PASS " + checks + " Home header and guard state checks");
        } catch (Throwable error) {
            result.putString("error", android.util.Log.getStackTraceString(error));
        } finally {
            if (home != null) { MainActivity current = home; main(current::finish); }
        }
        finish(status, result);
    }

    private View firstTile(MainActivity home) {
        RecyclerView grid = home.findViewById(R.id.grid);
        RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition(0);
        View card = holder == null ? null : holder.itemView.findViewById(R.id.card);
        return card == null || card.getWidth() == 0 ? null : card;
    }

    /** Umeng 11907087165126: "parameter must be a descendant of this view" at the toolbar in onTileFocused. */
    private void checkToolbarOutsideRoot(MainActivity home) {
        boolean[] ready = {false};
        long until = SystemClock.elapsedRealtime() + 15000;
        while (!ready[0] && SystemClock.elapsedRealtime() < until) {
            main(() -> ready[0] = firstTile(home) != null);
            if (!ready[0]) SystemClock.sleep(50);
        }
        check(ready[0], "first Home tile is laid out");
        main(() -> {
            View card = firstTile(home);
            home.onTileFocused(0, card);
            View toolbar = home.findViewById(R.id.topButtons);
            ViewGroup parent = (ViewGroup) toolbar.getParent();
            ViewGroup.LayoutParams params = toolbar.getLayoutParams();
            int index = parent.indexOfChild(toolbar);
            ViewGroup outside = home.findViewById(android.R.id.content);
            try {
                parent.removeView(toolbar);
                outside.addView(toolbar);
                check(home.findViewById(R.id.topButtons) == toolbar, "toolbar is still in the window");
                home.onTileFocused(0, card);
                outside.removeView(toolbar);
                check(home.findViewById(R.id.topButtons) == null, "toolbar has left the window");
                home.onTileFocused(0, card);
            } finally {
                // Put it back even after a failure: the next layout casts its params and would hide the real error.
                if (toolbar.getParent() != null) ((ViewGroup) toolbar.getParent()).removeView(toolbar);
                parent.addView(toolbar, index, params);
            }
            home.onTileFocused(0, card);
            check(true, "focus survives a toolbar outside root");
        });
    }

    private void checkGuardStateWhileLeaving(MainActivity home) throws Exception {
        Context context = getTargetContext();
        SharedPreferences state = context.getSharedPreferences("desktop_watchdog", 0);
        check(DesktopGuard.enabled(context), "guard is on by default");
        main(() -> {
            DesktopGuard.homeVisible(home, true);
            Intent settings = new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            DesktopGuard.allowIntent(home, settings);
            check(!state.getBoolean("home_visible", true), "guard sees the departure before the app starts");
            home.startActivity(settings);
        });
        File saved = new File(context.getApplicationInfo().dataDir, "shared_prefs/desktop_watchdog.xml");
        String text = "";
        long until = SystemClock.elapsedRealtime() + 10000;
        while (!text.contains("name=\"home_visible\" value=\"false\"") && SystemClock.elapsedRealtime() < until) {
            SystemClock.sleep(50);
            if (saved.isFile()) text = new String(Files.readAllBytes(saved.toPath()), StandardCharsets.UTF_8);
        }
        check(text.contains("name=\"home_visible\" value=\"false\""), "departure reaches the disk");
    }
}
