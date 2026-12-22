package com.gentv.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A tile reload ends extension content only when it concerns that extension. Runs only on an isolated emulator
 * with the reference provider installed ({@code -e home_content_reload_only true}). No real-TV or Home changes.
 */
public final class HomeContentReloadIntegration {
    private static final String PACKAGE = "com.gentv.example.homecontent";
    private static final String KEY = PACKAGE + "/com.gentv.example.ExampleActivity";
    private static final String MODE = "media_row";

    private final Instrumentation runner;
    private int checks;

    private HomeContentReloadIntegration(Instrumentation runner) { this.runner = runner; }

    static void run(Instrumentation runner) { new HomeContentReloadIntegration(runner).run(); }

    private void check(boolean okay, String why) {
        if (!okay) throw new AssertionError(why);
        checks++;
    }

    private static Field declared(Object object, String name) throws ReflectiveOperationException {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object field(Object object, String name) {
        try {
            return declared(object, name).get(object);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void ui(Runnable action) {
        Throwable[] failed = {null};
        runner.runOnMainSync(() -> {
            try { action.run(); } catch (Throwable e) { failed[0] = e; }
        });
        if (failed[0] != null) throw new AssertionError(failed[0]);
    }

    private void awaitContent(HomeContentController controller) throws InterruptedException {
        long until = SystemClock.elapsedRealtime() + 6000;
        boolean[] ready = {false};
        while (SystemClock.elapsedRealtime() < until) {
            ui(() -> {
                HomeContentModel model = (HomeContentModel) field(controller, "snapshot");
                ready[0] = controller.visible() && model != null && model.id.equals(MODE + "-1");
            });
            if (ready[0]) return;
            Thread.sleep(50);
        }
        throw new AssertionError("content not ready after " + checks + " checks; key=" + field(controller, "key"));
    }

    /** Runs {@code change} on the main thread, then waits until the tile reload it started has been applied. */
    private void reload(Activity home, Runnable change) throws InterruptedException {
        ui(() -> {
            try {
                declared(home, "tilesReady").setBoolean(home, false);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            change.run();
        });
        long until = SystemClock.elapsedRealtime() + 8000;
        boolean[] applied = {false};
        while (SystemClock.elapsedRealtime() < until) {
            ui(() -> applied[0] = (Boolean) field(home, "tilesReady"));
            if (applied[0]) { Thread.sleep(300); return; }   // let posted focus and layout work settle
            Thread.sleep(50);
        }
        throw new AssertionError("tile reload not applied after " + checks + " checks");
    }

    private void packageBroadcast(Activity home, String action, String pkg, boolean replacing) {
        Intent intent = new Intent(action, Uri.fromParts("package", pkg, null));
        if (replacing) intent.putExtra(Intent.EXTRA_REPLACING, true);
        ((BroadcastReceiver) field(home, "packageReceiver")).onReceive(home, intent);
    }

    private void reloadApps(Activity home) {
        try {
            Method method = home.getClass().getDeclaredMethod("reloadApps", boolean.class);
            method.setAccessible(true);
            method.invoke(home, false);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** As if the desktop store had moved to a new revision that leaves the first row as it is. */
    private void desktopChanged(Activity home) {
        try {
            Field revision = declared(home, "desktopRevision");
            revision.setInt(home, revision.getInt(home) - 1);
            Method method = home.getClass().getDeclaredMethod("applyDesktopChange");
            method.setAccessible(true);
            method.invoke(home);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void run() {
        Bundle result = new Bundle();
        int status = 0;
        Activity home = null;
        try {
            if (!(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish")))
                throw new IllegalStateException("emulator only");
            runner.setInTouchMode(false);
            Context ctx = runner.getTargetContext();
            HomeContentRegistry.Extension extension = HomeContentRegistry.find(ctx, KEY);
            check(extension != null, "reference provider discovered");
            HomeContentRegistry.allow(ctx, extension, true);
            // This fixture owns the fresh emulator's app data; no stock Home or device settings are changed.
            DesktopStore.initialize(ctx);
            Config cfg = Config.load(ctx);
            List<String> order = new ArrayList<>();
            order.add(KEY);
            check(Order.save(Order.file(ctx), new Order(Order.dockKey(cfg.dockApps), order, 1)), "fixture first-row order");
            ctx.startActivity(new Intent().setComponent(new ComponentName(PACKAGE, "com.gentv.example.ExampleActivity"))
                    .putExtra("example.mode", MODE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            Thread.sleep(300);
            home = runner.startActivitySync(new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Thread.sleep(1700);
            final Activity page = home;
            HomeContentController controller = (HomeContentController) field(page, "homeContent");
            awaitContent(controller);

            // 1. Focus inside the content; other apps are installed, updated and changed.
            Object[] before = new Object[3];
            ui(() -> {
                check(controller.enter(), "content takes focus");
                check(controller.inContent(), "content owns focus");
                before[0] = page.getCurrentFocus();
                before[1] = field(controller, "pane");
                before[2] = field(controller, "snapshot");
            });
            String[][] unrelated = {
                    {Intent.ACTION_PACKAGE_ADDED, "com.gentv.fixture.unrelated", ""},
                    {Intent.ACTION_PACKAGE_CHANGED, "com.google.android.gms", ""},
                    {Intent.ACTION_PACKAGE_REMOVED, "com.android.vending", "replacing"},
                    {Intent.ACTION_PACKAGE_ADDED, "com.android.vending", "replacing"},
                    {Intent.ACTION_PACKAGE_REMOVED, "com.gentv.fixture.unrelated", ""},
                    // Same prefix, another app.
                    {Intent.ACTION_PACKAGE_CHANGED, "com.gentv.example", ""},
            };
            for (String[] event : unrelated) {
                String what = event[0].substring(event[0].lastIndexOf('.') + 1) + " " + event[1];
                boolean replacedAway = Intent.ACTION_PACKAGE_REMOVED.equals(event[0]) && !event[2].isEmpty();
                if (replacedAway) {
                    // The first half of an update reloads nothing; the content must still be untouched.
                    ui(() -> packageBroadcast(page, event[0], event[1], true));
                    Thread.sleep(300);
                } else {
                    reload(page, () -> packageBroadcast(page, event[0], event[1], !event[2].isEmpty()));
                }
                ui(() -> {
                    check(controller.visible() && KEY.equals(controller.sourceKey()), what + " keeps the content");
                    check(field(controller, "pane") == before[1] && field(controller, "snapshot") == before[2],
                            what + " keeps the same session");
                    check(controller.inContent() && page.getCurrentFocus() == before[0], what + " keeps the focus");
                });
            }

            // 2. A reload that changes no tile: new mirrored artwork, then a desktop revision.
            reload(page, () -> reloadApps(page));
            ui(() -> {
                check(controller.visible() && field(controller, "pane") == before[1], "unchanged tiles keep the content");
                check(controller.inContent() && page.getCurrentFocus() == before[0], "unchanged tiles keep the focus");
            });
            reload(page, () -> desktopChanged(page));
            ui(() -> {
                check(controller.visible() && field(controller, "pane") == before[1], "a desktop change elsewhere keeps the content");
                check(controller.inContent() && page.getCurrentFocus() == before[0], "a desktop change elsewhere keeps the focus");
            });

            // 3. Focus on the source tile: the reload puts focus back on it and the session is the same one.
            ui(() -> check(controller.back(), "Back path leaves the content"));
            Thread.sleep(300);
            ui(() -> check(!controller.inContent() && page.getCurrentFocus() != null
                    && page.getCurrentFocus().getId() == R.id.card, "focus is on the source tile"));
            reload(page, () -> packageBroadcast(page, Intent.ACTION_PACKAGE_ADDED, "com.gentv.fixture.unrelated", false));
            ui(() -> {
                check(controller.visible() && field(controller, "pane") == before[1], "tile focus: reload keeps the content");
                View focus = page.getCurrentFocus();
                check(focus != null && focus.getId() == R.id.card && !controller.inContent(), "tile focus: reload keeps the tile focused");
                check(!page.findViewById(R.id.heroName).isShown(), "tile focus: the dock title stays hidden behind the content");
            });

            // 4. The source app itself changes: its content ends at once, as before, and focus goes to its tile.
            ui(() -> {
                check(controller.enter() && controller.inContent(), "content takes focus again");
                packageBroadcast(page, Intent.ACTION_PACKAGE_REMOVED, PACKAGE, true);
                check(!controller.visible() && field(controller, "pane") == null, "the source app's update ends its content");
                check(!controller.inContent(), "focus leaves the ended content");
                // The app is still installed here; only the consent bookkeeping of a real removal must not run.
                check(HomeContentRegistry.allowed(ctx, extension), "an update keeps the consent");
            });
            reload(page, () -> packageBroadcast(page, Intent.ACTION_PACKAGE_ADDED, PACKAGE, true));
            awaitContent(controller);
            ui(() -> {
                check(field(controller, "pane") != before[1], "the updated app gets a new session");
                View focus = page.getCurrentFocus();
                check(focus != null && focus.getId() == R.id.card, "focus is back on the source tile");
            });

            // 5. A reload takes the source app off Home: content ends and focus returns to the tiles.
            Object[] second = new Object[1];
            ui(() -> {
                check(controller.enter() && controller.inContent(), "content takes focus a third time");
                second[0] = field(controller, "pane");
            });
            Object adapter = field(page, "adapter");
            @SuppressWarnings("unchecked") Set<String> hidden = (Set<String>) field(adapter, "hidden");
            reload(page, () -> { hidden.add(PACKAGE); reloadApps(page); });
            Thread.sleep(500);
            ui(() -> {
                check(!controller.visible() && controller.sourceKey() == null, "content ends when its tile leaves Home");
                check(!controller.inContent(), "focus leaves content whose tile is gone");
                check(page.getCurrentFocus() != null, "focus lands somewhere on Home");
            });
            reload(page, () -> { hidden.remove(PACKAGE); reloadApps(page); });

            result.putString("result", "PASS " + checks + " checks; unrelated packages, unchanged tiles, source update, tile removal");
        } catch (Throwable error) {
            status = -1;
            result.putString("error", error.toString());
        } finally {
            if (home != null) { Activity page = home; ui(page::finish); }
        }
        runner.finish(status, result);
    }
}
