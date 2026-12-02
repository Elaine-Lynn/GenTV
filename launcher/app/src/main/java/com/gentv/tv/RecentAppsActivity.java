package com.gentv.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** A one-shot list of running recent user apps, with a guarded Close all action. */
public final class RecentAppsActivity extends Activity {
    private final List<RecentAppsCleanup.App> apps = new ArrayList<>();
    private TextView status;
    private LinearLayout list;
    private Button closeAll;
    private Button refresh;
    private volatile LocalAdbConnection connection;
    private boolean busy;
    private int port;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        port = ChildLocalAdb.reportedPort();
        if (port == 0) port = getPreferences(MODE_PRIVATE).getInt("recent_adb_port", 0);
        buildUi();
        if (port == 0) {
            status.setText(R.string.recent_apps_port_needed);
            refresh.setText(R.string.recent_apps_set_port);
        } else load();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF0B1423);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(60), dp(42), dp(60), dp(36));
        scroll.addView(content);

        TextView title = text(R.string.recent_apps_title, 32, 0xFFF7FAFF);
        content.addView(title);
        TextView explanation = text(R.string.recent_apps_explanation, 15, 0xFFABC1D5);
        LinearLayout.LayoutParams note = new LinearLayout.LayoutParams(-1, -2);
        note.topMargin = dp(10);
        content.addView(explanation, note);

        status = text(R.string.recent_apps_loading, 17, 0xFF83DBF0);
        LinearLayout.LayoutParams state = new LinearLayout.LayoutParams(-1, -2);
        state.topMargin = dp(26);
        content.addView(status, state);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, -2);
        listParams.topMargin = dp(16);
        content.addView(list, listParams);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
        actionParams.topMargin = dp(20);
        content.addView(actions, actionParams);
        refresh = button(R.string.recent_apps_refresh);
        refresh.setOnClickListener(v -> { if (port == 0) promptPort(); else load(); });
        actions.addView(refresh, new LinearLayout.LayoutParams(dp(180), dp(55)));
        closeAll = button(R.string.recent_apps_close_all);
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(dp(220), dp(55));
        closeParams.leftMargin = dp(14);
        actions.addView(closeAll, closeParams);
        closeAll.setEnabled(false);
        closeAll.setOnClickListener(v -> confirmClose());
        setContentView(scroll);
        refresh.requestFocus();
    }

    private void promptPort() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setHint(R.string.recent_apps_port_hint);
        input.setPadding(dp(20), dp(8), dp(20), dp(8));
        new AlertDialog.Builder(this)
                .setTitle(R.string.recent_apps_set_port)
                .setMessage(R.string.recent_apps_port_needed)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    try {
                        int entered = Integer.parseInt(input.getText().toString());
                        if (entered < 1 || entered > 65535) throw new NumberFormatException();
                        port = entered;
                        getPreferences(MODE_PRIVATE).edit().putInt("recent_adb_port", port).apply();
                        refresh.setText(R.string.recent_apps_refresh);
                        load();
                    } catch (NumberFormatException invalid) {
                        status.setText(R.string.recent_apps_port_invalid);
                    }
                }).show();
    }

    private void load() {
        if (busy) return;
        busy = true;
        closeAll.setEnabled(false);
        refresh.setEnabled(false);
        status.setText(R.string.recent_apps_loading);
        new Thread(() -> {
            List<RecentAppsCleanup.App> found = null;
            try (LocalAdbConnection adb = RecentAppsCleanup.connect(this, port)) {
                connection = adb;
                found = RecentAppsCleanup.list(this, adb);
            } catch (Exception ignored) { }
            connection = null;
            final List<RecentAppsCleanup.App> result = found;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                refresh.setEnabled(true);
                if (result == null) {
                    apps.clear();
                    list.removeAllViews();
                    status.setText(R.string.recent_apps_connection_failed);
                    refresh.setText(R.string.recent_apps_set_port);
                    refresh.setOnClickListener(v -> promptPort());
                    return;
                }
                refresh.setText(R.string.recent_apps_refresh);
                refresh.setOnClickListener(v -> load());
                apps.clear();
                apps.addAll(result);
                render();
            });
        }, "gentv-recent-list").start();
    }

    private void confirmClose() {
        if (busy || apps.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.recent_apps_close_all)
                .setMessage(getString(R.string.recent_apps_confirm, apps.size()))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.recent_apps_close_all, (dialog, which) -> close())
                .show();
    }

    private void close() {
        if (busy) return;
        busy = true;
        refresh.setEnabled(false);
        closeAll.setEnabled(false);
        status.setText(R.string.recent_apps_closing);
        List<RecentAppsCleanup.App> selected = new ArrayList<>(apps);
        new Thread(() -> {
            int closed = -1;
            try (LocalAdbConnection adb = RecentAppsCleanup.connect(this, port)) {
                connection = adb;
                closed = RecentAppsCleanup.close(this, adb, selected);
            } catch (Exception ignored) { }
            connection = null;
            final int count = closed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                refresh.setEnabled(true);
                if (count < 0) {
                    status.setText(R.string.recent_apps_close_failed);
                    closeAll.setEnabled(!apps.isEmpty());
                    return;
                }
                apps.clear();
                list.removeAllViews();
                closeAll.setEnabled(false);
                status.setText(getString(R.string.recent_apps_closed_count, count));
            });
        }, "gentv-recent-close").start();
    }

    private void render() {
        list.removeAllViews();
        status.setText(apps.isEmpty() ? R.string.recent_apps_empty : R.string.recent_apps_ready);
        closeAll.setEnabled(!apps.isEmpty());
        PackageManager manager = getPackageManager();
        for (RecentAppsCleanup.App app : apps) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(7), dp(16), dp(7));
            row.setBackground(panel());
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, dp(58));
            rowParams.bottomMargin = dp(8);
            list.addView(row, rowParams);
            ImageView icon = new ImageView(this);
            try {
                ApplicationInfo info = manager.getApplicationInfo(app.packageName, 0);
                icon.setImageDrawable(manager.getApplicationIcon(info));
            } catch (PackageManager.NameNotFoundException ignored) { }
            row.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView label = text(app.label, 17, 0xFFF7FAFF);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
            labelParams.leftMargin = dp(18);
            row.addView(label, labelParams);
        }
    }

    private TextView text(int resource, int size, int color) {
        return text(getString(resource), size, color);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private Button button(int label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(16);
        button.setTextColor(0xFFFFFFFF);
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = panel();
        focused.setColor(0xFF177A9B);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, panel());
        button.setBackground(states);
        return button;
    }

    private GradientDrawable panel() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF1B2B40);
        background.setCornerRadius(dp(13));
        background.setStroke(dp(1), 0xFF39536B);
        return background;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override protected void onDestroy() {
        LocalAdbConnection adb = connection;
        if (adb != null) try { adb.close(); } catch (java.io.IOException ignored) { }
        super.onDestroy();
    }
}
