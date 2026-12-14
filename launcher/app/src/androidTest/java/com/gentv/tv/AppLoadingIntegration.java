package com.gentv.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import androidx.recyclerview.widget.RecyclerView;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Isolated emulator regression checks for background app resources and Home lifecycle/focus. */
public final class AppLoadingIntegration extends Instrumentation {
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
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch release = new CountDownLatch(1);
        Activity home = null;
        try {
            check(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"),
                    "emulator only");
            check(getTargetContext().getPackageName().endsWith(".umengqa"), "isolated test package only");
            AtomicInteger labels = new AtomicInteger(), icons = new AtomicInteger();
            CountDownLatch loading = new CountDownLatch(1);
            ResolveInfo fixture = new ResolveInfo() {
                @Override public CharSequence loadLabel(PackageManager pm) {
                    if (Looper.myLooper() == Looper.getMainLooper()) throw new AssertionError("main-thread label I/O");
                    labels.incrementAndGet();
                    loading.countDown();
                    try { if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("main thread stalled"); }
                    catch (InterruptedException error) { throw new AssertionError(error); }
                    return "Async fixture";
                }
                @Override public Drawable loadIcon(PackageManager pm) {
                    if (Looper.myLooper() == Looper.getMainLooper()) throw new AssertionError("main-thread icon I/O");
                    icons.incrementAndGet();
                    return new ColorDrawable(0xff336699);
                }
            };
            fixture.activityInfo = new ActivityInfo();
            fixture.activityInfo.packageName = "com.gentv.fixture.async";
            fixture.activityInfo.name = "com.gentv.fixture.async.Main";
            fixture.activityInfo.applicationInfo = new android.content.pm.ApplicationInfo(getTargetContext().getApplicationInfo());
            fixture.activityInfo.applicationInfo.banner = 0;
            fixture.activityInfo.exported = true;
            AppAdapter adapter = new AppAdapter(getTargetContext(), null, 5, Config.load(getTargetContext()));
            Future<AppAdapter.LoadedApps> scan = worker.submit(() -> adapter.loadApps(Collections.singletonList(fixture)));
            check(loading.await(5, TimeUnit.SECONDS), "slow label load started off main");
            long began = SystemClock.elapsedRealtime();
            main(() -> check(true, "main looper responds while label loading is blocked"));
            check(SystemClock.elapsedRealtime() - began < 1000, "main thread stays responsive");
            release.countDown();
            AppAdapter.LoadedApps loaded = scan.get(15, TimeUnit.SECONDS);
            check(labels.get() == 1 && icons.get() == 1, "fixture assets loaded once on worker");
            main(() -> {
                adapter.reload(Collections.emptyList(), loaded);
                adapter.reload(Collections.emptyList(), loaded);
                check(adapter.positionOf("com.gentv.fixture.async/.Main") >= 0, "fixture tile survives cached rebuilds");
                check(labels.get() == 1 && icons.get() == 1, "cached reorder/folder rebuild does no resource I/O");
                try {
                    java.lang.reflect.Method icon = AppAdapter.class.getDeclaredMethod("activityIcon", android.content.ComponentName.class);
                    icon.setAccessible(true);
                    check(icon.invoke(adapter, new android.content.ComponentName("com.gentv.fixture.async",
                            "com.gentv.fixture.async.Main")) != null, "folder icon reuses scan even when package is absent from PackageManager");
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                adapter.clear();
            });
            checkBannerDrawing(worker);
            checkBrokenVideoCleanup();
            checkLockedServiceCallbacks();
            checkInstallerPermissionDenial();

            for (int cycle = 0; cycle < 4; cycle++) {
                home = startActivitySync(new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Activity current = home;
                boolean[] ready = {false};
                long until = SystemClock.elapsedRealtime() + 15000;
                while (!ready[0] && SystemClock.elapsedRealtime() < until) {
                    main(() -> {
                        RecyclerView grid = current.findViewById(R.id.grid);
                        ready[0] = grid != null && grid.getAdapter() != null && grid.getAdapter().getItemCount() > 0;
                    });
                    if (!ready[0]) SystemClock.sleep(50);
                }
                check(ready[0], "Home publishes asynchronous grid, cycle " + cycle);
                long[] first = {0};
                main(() -> {
                    RecyclerView grid = current.findViewById(R.id.grid);
                    first[0] = grid.getAdapter().getItemId(0);
                    grid.scrollToPosition(0);
                    current.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW);
                    check(grid.getAdapter().getItemCount() > 0, "visible Home survives artwork trim");
                });
                waitForIdleSync();
                Activity panel = startActivitySync(new Intent(getTargetContext(), QuickSettingsActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                main(panel::finish);
                waitForIdleSync();
                main(() -> {
                    RecyclerView grid = current.findViewById(R.id.grid);
                    check(grid.getAdapter().getItemCount() > 0 && grid.getAdapter().getItemId(0) == first[0],
                            "return from quick settings preserves tile identity and app list");
                });
                main(current::finish);
                home = null;
                waitForIdleSync();
            }
            status = -1;
            result.putString("result", "PASS " + checks + " app-loading and Home lifecycle checks");
        } catch (Throwable error) {
            result.putString("error", android.util.Log.getStackTraceString(error));
        } finally {
            release.countDown();
            worker.shutdownNow();
            if (home != null) { Activity current = home; main(current::finish); }
        }
        finish(status, result);
    }

    private void checkBannerDrawing(ExecutorService worker) throws Exception {
        android.content.Context context = new android.content.ContextWrapper(getTargetContext()) {
            @Override public android.content.Context getApplicationContext() { return this; }
            @Override public android.content.Context createPackageContext(String pkg, int flags)
                    throws PackageManager.NameNotFoundException {
                if (Looper.myLooper() == Looper.getMainLooper()) throw new AssertionError("draw loaded package resources on main");
                return super.createPackageContext(pkg, flags);
            }
        };
        AppBannerCache cache = new AppBannerCache(context, 320);
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        Drawable banner = worker.submit(() -> cache.resource(info, R.drawable.banner)).get(10, TimeUnit.SECONDS);
        check(banner != null, "bitmap banner metadata loaded on worker");
        main(cache::clear); // Force the first draw to miss both decoded pixels and package Resources.
        android.graphics.Bitmap output = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888);
        boolean[] drawn = {false};
        long until = SystemClock.elapsedRealtime() + 10000;
        while (!drawn[0] && SystemClock.elapsedRealtime() < until) {
            main(() -> {
                output.eraseColor(0xffff00ff);
                banner.setBounds(0, 0, 320, 180);
                banner.draw(new android.graphics.Canvas(output));
                drawn[0] = output.getPixel(160, 90) != 0xffff00ff;
            });
            if (!drawn[0]) SystemClock.sleep(30);
        }
        check(drawn[0], "cold banner is decoded off main and becomes drawable");
        main(cache::trim);
        output.recycle(); // Fixture bitmap was never attached to a hardware-rendered View.
    }

    private void checkBrokenVideoCleanup() {
        main(() -> {
            try {
                VideoWallpaperPlayer video = new VideoWallpaperPlayer(getTargetContext(),
                        new android.widget.FrameLayout(getTargetContext()));
                android.view.TextureView broken = new android.view.TextureView(getTargetContext()) {
                    @Override public boolean removeCallbacks(Runnable task) { throw new NullPointerException("fixture vendor callbacks"); }
                    @Override public void setVisibility(int value) { throw new NullPointerException("fixture vendor visibility"); }
                };
                java.lang.reflect.Field texture = VideoWallpaperPlayer.class.getDeclaredField("video");
                texture.setAccessible(true);
                texture.set(video, broken);
                AtomicInteger releases = new AtomicInteger();
                Object decoder = java.lang.reflect.Proxy.newProxyInstance(getTargetContext().getClassLoader(),
                        new Class<?>[]{com.google.android.exoplayer2.ExoPlayer.class}, (proxy, method, args) -> {
                            if (method.getName().equals("release")) { releases.incrementAndGet(); return null; }
                            if (method.getName().equals("getCurrentPosition")) return 0L;
                            return null;
                        });
                java.lang.reflect.Field player = VideoWallpaperPlayer.class.getDeclaredField("player");
                player.setAccessible(true);
                player.set(video, decoder);
                android.graphics.Bitmap held = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888);
                java.lang.reflect.Field frame = VideoWallpaperPlayer.class.getDeclaredField("heldBitmap");
                frame.setAccessible(true);
                frame.set(video, held);
                video.stop();
                video.close();
                video.close();
                check(releases.get() == 1 && !video.isActive(), "broken TextureView cannot prevent decoder release");
                check(!held.isRecycled(), "cleanup does not recycle a frame the renderer may still read");
                held.recycle(); // Unattached fixture, no RenderThread owns it.
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
    }

    private void checkLockedServiceCallbacks() {
        main(() -> {
            boolean[] unlocked = {false};
            AtomicInteger reads = new AtomicInteger();
            HomeKeyService service = new HomeKeyService() {
                @Override boolean userUnlocked() { return unlocked[0]; }
                @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
                    if (!unlocked[0]) throw new AssertionError("credential storage accessed before unlock");
                    reads.incrementAndGet();
                    return getTargetContext().getSharedPreferences(name, mode);
                }
            };
            try {
                java.lang.reflect.Field ready = HomeKeyService.class.getDeclaredField("configReady");
                ready.setAccessible(true);
                java.lang.reflect.Method load = HomeKeyService.class.getDeclaredMethod("loadConfig");
                load.setAccessible(true);
                android.view.KeyEvent key = new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                check(!service.onKeyEvent(key), "pre-config remote key stays with Android");
                ready.setBoolean(service, true); // Even a stale ready flag must not bypass the unlock check.
                check(!service.onKeyEvent(key), "locked service does not read key-mapping preferences");
                android.view.accessibility.AccessibilityEvent event = android.view.accessibility.AccessibilityEvent.obtain(
                        android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
                try { service.onAccessibilityEvent(event); } finally { event.recycle(); }
                load.invoke(service);
                check(!ready.getBoolean(service) && reads.get() == 0, "locked configuration refresh is deferred");
                unlocked[0] = true;
                check(!service.onKeyEvent(key) && reads.get() == 0, "unlock alone does not expose partially loaded config");
                ready.setBoolean(service, true);
                check(!service.onKeyEvent(key) && reads.get() > 0, "ready unlocked service reads mappings normally");
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
    }

    private void checkInstallerPermissionDenial() {
        main(() -> {
            AtomicInteger denied = new AtomicInteger();
            Activity activity = new Activity() {
                @Override public PackageManager getPackageManager() { return getTargetContext().getPackageManager(); }
                @Override public void startActivity(Intent intent) {
                    denied.incrementAndGet();
                    throw new SecurityException("fixture vendor install denial");
                }
            };
            try {
                java.lang.reflect.Method start = ApkInstaller.class.getDeclaredMethod("start", Activity.class,
                        android.net.Uri.class, int.class);
                start.setAccessible(true);
                Object opened = start.invoke(null, activity, android.net.Uri.parse("content://fixture/verified.apk"), -1);
                check(Boolean.FALSE.equals(opened) && denied.get() > 0, "install permission denial returns failure without crashing");
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
    }
}
