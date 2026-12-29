package com.gentv.tv;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;

/** Window transitions for GenTV's opaque pages. Translucent activities own their own animation. */
final class ActivityTransitions {
    enum Route {
        SYSTEM(0, 0),
        OPEN(R.anim.page_enter, R.anim.page_hold_open),
        CLOSE(R.anim.page_hold_close, R.anim.page_exit),
        GALLERY_FROM_PANEL(R.anim.gallery_enter, R.anim.gallery_panel_exit);

        final int enter, exit;

        Route(int enter, int exit) {
            this.enter = enter;
            this.exit = exit;
        }
    }

    private ActivityTransitions() { }

    static void start(Activity source, Intent target, int requestCode) {
        ComponentName component = target.getComponent();
        Route route = component != null && source.getPackageName().equals(component.getPackageName())
                ? route(component.getClassName(), source instanceof Page, source instanceof QuickSettingsActivity,
                        target.getFlags())
                : Route.SYSTEM;
        if (requestCode < 0) source.startActivity(target);
        else source.startActivityForResult(target, requestCode);
        if (route != Route.SYSTEM) apply(source, route);
    }

    static Route route(String target, boolean fromPage, boolean fromPanel, int flags) {
        if ((flags & Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0) return Route.SYSTEM;
        if (target.equals(MainActivity.class.getName()) && fromPage) return Route.CLOSE;
        if (target.equals(WallpaperGalleryActivity.class.getName())) {
            return fromPanel ? Route.GALLERY_FROM_PANEL : Route.OPEN;
        }
        if (target.equals(LauncherSettingsActivity.class.getName())
                || target.equals(HomeContentSettingsActivity.class.getName())
                || target.equals(LocalWallpaperPickerActivity.class.getName())
                || target.equals(FileTransferActivity.class.getName())
                || target.equals(ChildSettingsActivity.class.getName())) return Route.OPEN;
        return Route.SYSTEM;
    }

    static boolean enabled(boolean animations, boolean reducedMotion, boolean animatorsEnabled) {
        return animations && !reducedMotion && animatorsEnabled;
    }

    @SuppressWarnings("deprecation") // The window override is available across API 17–34.
    private static void apply(Activity activity, Route route) {
        Config config = Config.load(activity);
        boolean animate = enabled(config.animations, config.reducedMotion, CompatApi.animatorsEnabled(activity));
        activity.overridePendingTransition(animate ? route.enter : 0, animate ? route.exit : 0);
    }

    public abstract static class Page extends Activity {
        @Override public void finish() {
            boolean finishing = isFinishing();
            super.finish();
            if (!finishing && isFinishing()) apply(this, Route.CLOSE);
        }
    }
}
