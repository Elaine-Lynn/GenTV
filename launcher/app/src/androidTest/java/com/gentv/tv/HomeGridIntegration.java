package com.gentv.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Isolated emulator check of media_grid surfaces, with the reference provider installed: a card's own surface shows
 * until its picture is there, then the wallpaper is behind a translucent picture, focused or not.
 */
public final class HomeGridIntegration extends Instrumentation {
    private static final String PACKAGE = "com.gentv.example.homecontent";
    private static final String KEY = PACKAGE + "/com.gentv.example.ExampleActivity";
    private int checks;
    /** {@code -e hold true}: leave the grid on screen for a while, to look at it. */
    private boolean hold;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        hold = args != null && "true".equals(args.getString("hold"));
        start();
    }

    private void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    private static Object field(Object object, String name) {
        try {
            Field field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(object);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void ui(Runnable action) {
        Throwable[] failed = {null};
        runOnMainSync(() -> { try { action.run(); } catch (Throwable e) { failed[0] = e; } });
        if (failed[0] != null) throw new AssertionError(failed[0]);
    }

    private interface Condition { boolean met(); }

    private void await(Condition condition, String message) {
        long until = SystemClock.elapsedRealtime() + 8000;
        boolean[] met = {false};
        while (!met[0] && SystemClock.elapsedRealtime() < until) {
            ui(() -> met[0] = condition.met());
            if (!met[0]) SystemClock.sleep(50);
        }
        check(met[0], message);
    }

    private String picture(String name) {
        try {
            return "android.resource://" + PACKAGE + "/" + getTargetContext().getPackageManager().getResourcesForApplication(PACKAGE).getIdentifier(name, "raw", PACKAGE);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    private JSONObject item(String id, String image, boolean background) throws Exception {
        return new JSONObject().put("id", id).put("title", id).put("image", image).put("imageAsBackground", background)
                .put("activity", KEY).put("actionId", id);
    }

    private static FrameLayout card(HomeContentController controller, String id) {
        View card = ((ViewGroup) field(controller, "pane")).findViewWithTag(id);
        return (FrameLayout) card;
    }

    private static Drawable art(FrameLayout card) { return ((ImageView) card.getChildAt(0)).getDrawable(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int status = 0;
        Activity home = null;
        try {
            check(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"),
                    "emulator only");
            check(getTargetContext().getPackageName().endsWith(".umengqa"), "isolated test package only");
            setInTouchMode(false);
            Context ctx = getTargetContext();
            HomeContentRegistry.Extension extension = HomeContentRegistry.find(ctx, KEY);
            check(extension != null, "reference provider discovered");
            HomeContentRegistry.allow(ctx, extension, true);
            DesktopStore.initialize(ctx);
            List<String> order = new ArrayList<>();
            order.add(KEY);
            check(Order.save(Order.file(ctx), new Order(Order.dockKey(Config.load(ctx).dockApps), order, 1)), "first-row order");
            ctx.startActivity(new Intent().setComponent(new ComponentName(PACKAGE, "com.gentv.example.ExampleActivity"))
                    .putExtra("example.mode", "media_row").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            SystemClock.sleep(300);
            home = startActivitySync(new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            HomeContentController controller = (HomeContentController) field(home, "homeContent");
            await(() -> controller.visible() && field(controller, "snapshot") != null, "content ready");

            // stress_over is wider than the host accepts, so it never becomes a picture.
            JSONArray items = new JSONArray()
                    .put(item("lead", picture("stress_alpha"), false))
                    .put(item("solid", picture("landscape"), false))
                    .put(item("broken", picture("stress_over"), false))
                    .put(item("row", picture("stress_alpha"), true))
                    .put(item("broken-row", picture("stress_over"), true));
            HomeContentModel model = HomeContentModel.parse(new JSONObject().put("protocolMajor", 1).put("snapshotId", "grid")
                    .put("template", "media_grid").put("title", "Grid").put("subtitle", "").put("privacy", "public")
                    .put("ttlSeconds", 300).put("items", items).toString());
            ui(() -> {
                try {
                    Method show = HomeContentController.class.getDeclaredMethod("show", HomeContentModel.class, int.class);
                    show.setAccessible(true);
                    show.invoke(controller, model, field(controller, "generation"));
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
                check(card(controller, "lead").getBackground() != null, "the surface shows while the picture loads");
            });
            await(() -> art(card(controller, "lead")) != null && art(card(controller, "solid")) != null
                    && art(card(controller, "row")) != null, "pictures loaded");
            SystemClock.sleep(2200);   // the host's own limit for one picture
            ui(() -> {
                check(((BitmapDrawable) art(card(controller, "lead"))).getBitmap().hasAlpha(), "translucency survives decoding");
                check(!((BitmapDrawable) art(card(controller, "solid"))).getBitmap().hasAlpha(), "a photo stays opaque");
            });
            for (String focused : new String[]{"lead", "solid", "broken", "row", "broken-row", "lead"}) ui(() -> {
                check(card(controller, focused).requestFocus(), focused + " takes focus");
                for (String id : new String[]{"lead", "solid", "row"})
                    check(card(controller, id).getBackground() == null, id + " has no surface; focus on " + focused);
                for (String id : new String[]{"broken", "broken-row"})
                    check(card(controller, id).getBackground() != null, id + " keeps its surface; focus on " + focused);
                check(card(controller, focused).getForeground() != null, focused + " has a focus outline");
            });
            status = -1;
            result.putString("result", "PASS " + checks + " media_grid surface checks");
            if (hold) SystemClock.sleep(12000);
        } catch (Throwable error) {
            result.putString("error", android.util.Log.getStackTraceString(error));
        } finally {
            if (home != null) { Activity page = home; ui(page::finish); }
        }
        finish(status, result);
    }
}
