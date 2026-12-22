package com.gentv.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.BitmapDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * The optional GHCP {@code layout} template against the reference provider: drawing, focus by position, the keys at
 * the content's edge, opening an action and a foreground refresh. Runs only on an isolated emulator
 * ({@code -e home_layout_only true}); it writes that emulator's first-row order and consent for the sample.
 */
public final class HomeLayoutIntegration {
    private static final String PACKAGE = "com.gentv.example.homecontent", ACTIVITY = "com.gentv.example.ExampleActivity";
    private final Instrumentation runner;
    private int checks;

    private HomeLayoutIntegration(Instrumentation runner) { this.runner = runner; }

    static void run(Instrumentation runner) { new HomeLayoutIntegration(runner).run(); }

    private interface Condition { boolean met() throws Exception; }

    private void check(boolean okay, String why) { if (!okay) throw new AssertionError(why); checks++; }

    private static Object field(Object object, String name) throws Exception {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private void ui(Runnable action) {
        Throwable[] failed = {null};
        runner.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failed[0] = error; } });
        if (failed[0] != null) throw new AssertionError(failed[0]);
    }

    /** Polls {@code condition} on the main thread for up to eight seconds: a loaded emulator's first frame is slow. */
    private boolean await(Condition condition) throws Exception {
        long until = SystemClock.elapsedRealtime() + 8000;
        boolean[] met = {false};
        while (SystemClock.elapsedRealtime() < until) {
            ui(() -> { try { met[0] = condition.met(); } catch (Exception error) { throw new AssertionError(error); } });
            if (met[0]) return true;
            Thread.sleep(50);
        }
        return false;
    }

    private void key(int code) {
        android.app.UiAutomation automation = runner.getUiAutomation();
        long time = SystemClock.uptimeMillis();
        boolean down = automation.injectInputEvent(new KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0), true);
        boolean up = automation.injectInputEvent(new KeyEvent(time, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0), true);
        if (!down || !up) throw new AssertionError("key injection failed: " + code);
    }

    private static View text(View view, String needle) {
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(needle)) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View found = text(((ViewGroup) view).getChildAt(i), needle);
            if (found != null) return found;
        }
        return null;
    }

    private static boolean hasPicture(View view) {
        if (view instanceof ImageView) return ((ImageView) view).getDrawable() instanceof BitmapDrawable;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            if (hasPicture(((ViewGroup) view).getChildAt(i))) return true;
        return false;
    }

    private static boolean accessibleText(AccessibilityNodeInfo node, String needle) {
        if (node == null) return false;
        if (node.getText() != null && node.getText().toString().contains(needle)) return true;
        for (int i = 0; i < node.getChildCount(); i++) if (accessibleText(node.getChild(i), needle)) return true;
        return false;
    }

    private static int pictures(View view) {
        if (view instanceof ImageView) return ((ImageView) view).getDrawable() instanceof BitmapDrawable ? 1 : 0;
        int total = 0;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) total += pictures(((ViewGroup) view).getChildAt(i));
        return total;
    }

    private static android.widget.HorizontalScrollView shelf(View view) {
        if (view instanceof android.widget.HorizontalScrollView) return (android.widget.HorizontalScrollView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            android.widget.HorizontalScrollView found = shelf(((ViewGroup) view).getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /** Whether {@code view} lies within the shelf's own left and right edges, where the shelf does not cut it. */
    private static boolean inside(View shelf, View view) {
        int[] outer = new int[2], inner = new int[2];
        shelf.getLocationOnScreen(outer);
        view.getLocationOnScreen(inner);
        return inner[0] >= outer[0] && inner[0] + view.getWidth() * view.getScaleX() <= outer[0] + shelf.getWidth();
    }

    private void example(Context context, String mode) {
        context.startActivity(new Intent().setComponent(new ComponentName(PACKAGE, ACTIVITY)).putExtra("example.mode", mode)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    private static Object focusTag(Activity page) {
        View focus = page.getCurrentFocus();
        return focus == null ? null : focus.getTag();
    }

    /**
     * Waits until the sample's page {@code mode} is the one on screen and stays there. A mode change makes the
     * sample send INVALIDATE, which clears the content and returns focus to the tile (guide 4.3); it can arrive
     * just after a request of the host's own already drew the new page, so the page is only used once that is over.
     */
    private boolean drawn(HomeContentController controller, String mode) throws Exception {
        Condition shown = () -> { HomeContentModel model = (HomeContentModel) field(controller, "snapshot");
            return controller.visible() && model != null && model.layout != null && model.id.startsWith(mode + "-"); };
        if (!await(shown)) return false;
        Thread.sleep(900);
        return await(shown);
    }

    /**
     * The sample's stress pages (LayoutGallery): unusual arrangements, values at and past every limit, and snapshots
     * that must be refused. A mode change makes the sample invalidate, which the host honours once a second.
     */
    private void gallery(Context context, Activity page, HomeContentController controller) throws Exception {
        String[] accepted = {"layout_dashboard", "layout_mosaic", "layout_poster", "layout_shelves", "layout_images",
                "layout_max", "layout_extreme", "layout_unknown", "layout_bytes", "layout_live"};
        for (String mode : accepted) {
            Thread.sleep(1100);
            example(context, mode);
            check(drawn(controller, mode), mode + " drawn");
            HomeContentModel model = (HomeContentModel) field(controller, "snapshot");
            View pane = (View) field(controller, "pane");
            if (mode.equals("layout_dashboard")) {
                ui(() -> check(controller.enter() && "dash-resume".equals(focusTag(page)), "dashboard entered at its first action"));
                key(KeyEvent.KEYCODE_DPAD_DOWN);
                check(await(() -> "dash-queue".equals(focusTag(page))), "Down reaches the action below");
            } else if (mode.equals("layout_mosaic")) {
                ui(() -> check(controller.enter() && "mo-big".equals(focusTag(page)), "mosaic entered at the large card"));
                java.util.Set<Object> seen = new java.util.HashSet<>();
                // Up and down the middle column, then across to the pills: every card is reachable by position.
                int[] walk = {KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT};
                StringBuilder trail = new StringBuilder();
                Object entered = field(controller, "snapshot");
                long began = SystemClock.elapsedRealtime();
                for (int code : walk) { key(code); Thread.sleep(150); ui(() -> { try { seen.add(focusTag(page));
                    trail.append(' ').append(KeyEvent.keyCodeToString(code).substring(13)).append('>').append(focusTag(page))
                            .append(controller.visible() ? "" : "(hidden)").append(field(controller, "snapshot") == entered ? "" : "(new snapshot)");
                } catch (Exception error) { throw new AssertionError(error); } }); }
                check(seen.containsAll(java.util.Arrays.asList("mo-top", "mo-a", "mo-b", "mo-pill-0", "mo-pill-1", "mo-pill-2", "mo-big")),
                        "every mosaic card takes focus:" + trail + "; invalidated " + ((Long) field(controller, "lastInvalidation") - began)
                                + " ms after the walk began; focus=" + page.getCurrentFocus());
            } else if (mode.equals("layout_poster")) {
                ui(() -> check(controller.enter() && "po-0".equals(focusTag(page)), "poster entered at its first button"));
                key(KeyEvent.KEYCODE_DPAD_RIGHT); key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(await(() -> "po-2".equals(focusTag(page))), "Right walks the buttons");
            } else if (mode.equals("layout_shelves")) {
                ui(() -> check(controller.enter() && "sh-film-0".equals(focusTag(page)), "two shelves entered at the first poster"));
                for (int i = 1; i < 12; i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(await(() -> "sh-film-11".equals(focusTag(page))), "the lower shelf scrolls to its last poster");
                key(KeyEvent.KEYCODE_DPAD_UP);
                check(await(() -> String.valueOf(focusTag(page)).startsWith("sh-chip-")), "Up reaches the other shelf: " + focusTag(page));
                check(controller.inContent(), "focus stays inside the content between shelves");
                // More presses than chips: at a shelf's end Left stays, and does not jump down to a poster.
                for (int i = 0; i < 12; i++) key(KeyEvent.KEYCODE_DPAD_LEFT);
                check(await(() -> "sh-chip-0".equals(focusTag(page))), "Left walks the upper shelf to its first chip and stops: " + focusTag(page));
                for (int i = 0; i < 12; i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(await(() -> "sh-chip-9".equals(focusTag(page))), "Right stops at the last chip: " + focusTag(page));
                for (int i = 0; i < 9; i++) key(KeyEvent.KEYCODE_DPAD_LEFT);
                key(KeyEvent.KEYCODE_DPAD_DOWN);
                check(await(() -> String.valueOf(focusTag(page)).startsWith("sh-film-")), "Down returns to the lower shelf: " + focusTag(page));
            } else if (mode.equals("layout_images")) {
                // Sixteen nodes; a missing resource and a picture wider than 8192 px stay empty.
                check(await(() -> pictures(pane) == 14), "fourteen of sixteen pictures decoded: " + pictures(pane));
                Thread.sleep(2500);
                ui(() -> check(pictures(pane) == 14, "the two bad pictures stay empty: " + pictures(pane)));
            } else if (mode.equals("layout_max")) {
                check(model.layout.actions.size() == 24, "24 actions accepted");
                check(await(() -> pictures(pane) == 16), "all sixteen pictures decoded: " + pictures(pane));
                ui(() -> check(controller.enter() && "max-0".equals(focusTag(page)), "the largest page takes focus"));
                key(KeyEvent.KEYCODE_DPAD_DOWN);
                check(await(() -> "max-12".equals(focusTag(page))), "Down reaches the second shelf: " + focusTag(page));
            } else if (mode.equals("layout_extreme")) {
                ui(() -> check(controller.enter() && "ex-ok".equals(focusTag(page)), "clamped page entered"));
                key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(await(() -> "ex-scale".equals(focusTag(page))), "Right reaches the second button");
                ui(() -> check(page.getCurrentFocus().getScaleX() <= 1.081f, "focus scale clamped: " + page.getCurrentFocus().getScaleX()));
                key(KeyEvent.KEYCODE_DPAD_RIGHT); key(KeyEvent.KEYCODE_DPAD_DOWN);
                Thread.sleep(300);
                ui(() -> check(!"ex-zero".equals(focusTag(page)) && !"ex-off".equals(focusTag(page)),
                        "a node with no room or off the canvas never takes focus: " + focusTag(page)));
            } else if (mode.equals("layout_unknown")) {
                ui(() -> {
                    check(text(pane, "两层未知类型") != null && text(pane, "hologram") != null, "fallback nodes drawn");
                    check(controller.enter() && "un-ok".equals(focusTag(page)), "action beside unknown nodes works");
                });
            } else if (mode.equals("layout_live")) {
                ui(() -> check(controller.enter() && "live-0".equals(focusTag(page)), "refreshing page entered"));
                key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(await(() -> "live-1".equals(focusTag(page))), "Right on the refreshing page");
                for (int round = 0; round < 3; round++) {
                    HomeContentModel before = (HomeContentModel) field(controller, "snapshot");
                    check(await(() -> field(controller, "snapshot") != before), "the host asks again before the page expires");
                    check(!((HomeContentModel) field(controller, "snapshot")).id.equals(before.id), "each answer is a different page: " + before.id);
                    check(await(() -> controller.visible() && "live-1".equals(focusTag(page))), "focus survives a changed page: " + focusTag(page));
                }
                // A key in the instant between a refresh rebuilding the page and its first layout: no node has a
                // place yet, so the press must be swallowed and not read as "nothing below", which would drop focus
                // back to the tile.
                ui(() -> { try {
                    Method show = controller.getClass().getDeclaredMethod("show", HomeContentModel.class, int.class);
                    show.setAccessible(true);
                    show.invoke(controller, field(controller, "snapshot"), field(controller, "generation"));
                    View fresh = page.getCurrentFocus();
                    check("live-1".equals(fresh.getTag()) && fresh.getWidth() == 0, "a rebuilt page holds focus before its first layout");
                    long now = SystemClock.uptimeMillis();
                    for (int code : new int[]{KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT})
                        fresh.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
                    check(page.getCurrentFocus() == fresh, "a key before the first layout moves nothing: " + focusTag(page));
                    check(controller.canMoveDown(), "before the first layout nothing is reported as an edge");
                } catch (Exception error) { throw new AssertionError(error); } });
                Thread.sleep(300);
                ui(() -> check(controller.inContent() && "live-1".equals(focusTag(page)), "focus is still on its card after that key: " + focusTag(page)));
                key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(await(() -> "live-2".equals(focusTag(page))), "keys work again once the page is laid out");
            }
            if (controller.inContent()) { key(KeyEvent.KEYCODE_BACK); check(await(() -> !controller.inContent()), "Back leaves " + mode); }
        }
        String[] refused = {"layout_over_nodes", "layout_over_depth", "layout_over_focus", "layout_over_images", "layout_over_scroll",
                "layout_over_bytes", "layout_bad_type", "layout_bad_color", "layout_bad_nested", "layout_bad_image", "layout_bad_id",
                "layout_bad_level"};
        for (String mode : refused) {
            Thread.sleep(1100);
            example(context, "layout");
            check(drawn(controller, "layout"), "known good page before " + mode);
            Thread.sleep(1100);
            example(context, mode);
            check(await(() -> !controller.visible()), mode + " takes the good page away");
            Thread.sleep(1500);
            ui(() -> check(!controller.visible() && !controller.inContent(), mode + " refused whole"));
        }
        Thread.sleep(1100);
        example(context, "layout");
        check(drawn(controller, "layout"), "a good page is drawn again after the refusals");
    }

    private void run() {
        Bundle result = new Bundle();
        int status = 0;
        Activity home = null;
        try {
            if (!(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish")))
                throw new IllegalStateException("emulator only");
            runner.setInTouchMode(false);
            Context context = runner.getTargetContext();
            String key = PACKAGE + "/" + ACTIVITY;
            HomeContentRegistry.Extension extension = HomeContentRegistry.find(context, key);
            check(extension != null, "reference provider discovered");
            HomeContentRegistry.allow(context, extension, true);
            // This fixture owns the isolated emulator's app data; no stock Home or device settings are changed.
            DesktopStore.initialize(context);
            Config config = Config.load(context);
            List<String> order = new ArrayList<>();
            order.add(key);
            check(Order.save(Order.file(context), new Order(Order.dockKey(config.dockApps), order, 1)), "fixture first-row order");
            example(context, "layout");
            Thread.sleep(600);
            home = runner.startActivitySync(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Activity page = home;
            HomeContentController controller = (HomeContentController) field(page, "homeContent");
            View content = page.findViewById(android.R.id.content);

            boolean shown = await(() -> { HomeContentModel model = (HomeContentModel) field(controller, "snapshot");
                return controller.visible() && model != null && model.layout != null; });
            String[] state = {""};
            if (!shown) ui(() -> { try { state[0] = "key=" + field(controller, "key") + ", snapshot=" + field(controller, "snapshot")
                    + ", visible=" + controller.visible() + ", height=" + field(controller, "availableHeight")
                    + ", focus=" + page.getCurrentFocus() + ", window=" + page.hasWindowFocus(); } catch (Exception error) { state[0] = error.toString(); } });
            check(shown, "layout snapshot accepted and shown: " + state[0]);
            ui(() -> {
                check(text(content, "18°") != null, "display-only panel drawn");
                check(text(content, "山与海 · 2") != null, "second card drawn");
                check(controller.enter(), "Up from the tile enters the layout");
                check("film-0".equals(focusTag(page)), "initialFocus takes focus: " + focusTag(page));
                check(((FrameLayout) page.getCurrentFocus()).getForeground() != null, "host focus ring drawn");
                check(!controller.canMoveDown(), "nothing below a card: Down belongs to the host");
            });
            check(await(() -> hasPicture(page.getCurrentFocus())), "card picture decoded for its node");

            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            check(await(() -> "film-1".equals(focusTag(page))), "Right moves to the next card");
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            Thread.sleep(200);
            ui(() -> check("film-1".equals(focusTag(page)), "Right with nothing that way stays put: " + focusTag(page)
                    + ", visible=" + controller.visible() + ", inContent=" + controller.inContent()));
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            check(await(() -> "film-0".equals(focusTag(page))), "Left moves back");
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            Thread.sleep(200);
            ui(() -> check("film-0".equals(focusTag(page)), "the display-only panel never takes focus"));

            key(KeyEvent.KEYCODE_DPAD_UP);
            check(await(() -> !controller.inContent()), "Up with nothing above leaves for the top bar");
            ui(() -> check(controller.visible() && controller.canEnterFromTop(), "content stays while focus is on the top bar"));
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            check(await(() -> "film-0".equals(focusTag(page))), "Down from the top bar returns to the card that went up");

            key(KeyEvent.KEYCODE_DPAD_CENTER);
            long opened = SystemClock.elapsedRealtime() + 4000;
            boolean arrived = false;
            while (!arrived && SystemClock.elapsedRealtime() < opened) {
                arrived = accessibleText(runner.getUiAutomation().getRootInActiveWindow(), "episode-0");
                if (!arrived) Thread.sleep(100);
            }
            check(arrived, "OK opens the node's own action");
            key(KeyEvent.KEYCODE_BACK);
            check(await(() -> "film-0".equals(focusTag(page))), "returning restores the selected node");

            Object before = field(controller, "snapshot");
            ui(() -> { try { Method refresh = controller.getClass().getDeclaredMethod("refreshSnapshot");
                refresh.setAccessible(true); refresh.invoke(controller); } catch (Exception error) { throw new AssertionError(error); } });
            check(await(() -> field(controller, "snapshot") != before), "foreground refresh replaced the snapshot");
            check(await(() -> controller.visible() && "film-0".equals(focusTag(page)) && page.getCurrentFocus().getWidth() > 0),
                    "refresh keeps the layout and its focus: " + focusTag(page));
            ui(() -> { try {
                check(hasPicture(page.getCurrentFocus()), "refresh keeps the decoded picture");
                check(((List<?>) field(controller, "images")).size() <= 2, "refresh does not accumulate bitmaps");
            } catch (Exception error) { throw new AssertionError(error); } });

            key(KeyEvent.KEYCODE_DPAD_DOWN);
            check(await(() -> !controller.inContent()), "Down with nothing below returns to the source tile");

            // A shelf of twelve posters beside a fixed panel: more pictures than the image workers take at once.
            example(context, "layout_shelf");
            check(await(() -> { HomeContentModel model = (HomeContentModel) field(controller, "snapshot");
                return controller.visible() && model != null && "layout_shelf-1".equals(model.id); }), "shelf layout shown");
            check(await(() -> pictures((View) field(controller, "pane")) == 12), "all twelve pictures decoded, not only the first ten");
            ui(() -> check(controller.enter() && "film-0".equals(focusTag(page)), "shelf entered at its first poster"));
            android.widget.HorizontalScrollView[] shelf = {null};
            ui(() -> { try { shelf[0] = shelf((View) field(controller, "pane")); } catch (Exception error) { throw new AssertionError(error); } });
            check(shelf[0] != null && shelf[0].getScrollX() == 0, "shelf starts unscrolled");
            for (int i = 1; i < 12; i++) {
                String expected = "film-" + i;
                key(KeyEvent.KEYCODE_DPAD_RIGHT);
                check(await(() -> expected.equals(focusTag(page))), "Right reaches " + expected);
            }
            Thread.sleep(500);
            int[] scrolled = {0};
            ui(() -> { scrolled[0] = shelf[0].getScrollX();
                check(scrolled[0] > 0 && inside(shelf[0], page.getCurrentFocus()), "focus scrolled the last poster fully into the shelf: " + scrolled[0]);
                check(!controller.canMoveDown(), "nothing below the shelf"); });
            Object shelfBefore = field(controller, "snapshot");
            ui(() -> { try { Method refresh = controller.getClass().getDeclaredMethod("refreshSnapshot");
                refresh.setAccessible(true); refresh.invoke(controller); } catch (Exception error) { throw new AssertionError(error); } });
            check(await(() -> field(controller, "snapshot") != shelfBefore), "shelf refresh replaced the snapshot");
            check(await(() -> "film-11".equals(focusTag(page)) && page.getCurrentFocus().getWidth() > 0), "shelf refresh laid out with focus restored: " + focusTag(page));
            ui(() -> { try {
                android.widget.HorizontalScrollView now = shelf((View) field(controller, "pane"));
                check(now != shelf[0], "refresh rebuilt the shelf");
                check("film-11".equals(focusTag(page)), "refresh kept focus on the last poster: " + focusTag(page));
                check(Math.abs(now.getScrollX() - scrolled[0]) <= 2, "refresh kept the shelf where it was: " + now.getScrollX() + " vs " + scrolled[0]);
                check(pictures(now) == 12, "refresh kept all twelve pictures");
            } catch (Exception error) { throw new AssertionError(error); } });
            for (int i = 10; i >= 0; i--) {
                String expected = "film-" + i;
                key(KeyEvent.KEYCODE_DPAD_LEFT);
                check(await(() -> expected.equals(focusTag(page))), "Left reaches " + expected);
            }
            key(KeyEvent.KEYCODE_BACK);
            check(await(() -> !controller.inContent()), "Back returns to the source tile");
            gallery(context, page, controller);
            check(!page.isFinishing(), "Home remains open");
            result.putString("result", "PASS " + checks + " checks; layout drawing, focus by position, edge keys, action, refresh, a scrolling shelf and the sample's stress pages");
        } catch (Throwable error) {
            status = -1;
            result.putString("error", error.toString());
        } finally {
            if (home != null) { Activity page = home; ui(page::finish); }
        }
        runner.finish(status, result);
    }
}
