package com.gentv.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Shared, main-thread-owned picker snapshots. Package enumeration and labels run on one worker. */
final class LaunchableAppCatalog {
    private static LaunchableAppCatalog instance;
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Executor worker = Executors.newSingleThreadExecutor(PageWorker.daemonThreads("launchable-apps"));
    private final Map<Locale, Entry> entries = new HashMap<>();
    private final List<Subscription> subscriptions = new ArrayList<>();

    private static final class Entry {
        Map<String, String> apps;
        volatile boolean stale;
    }

    private static final class Subscription {
        final Context context;
        final Consumer<Map<String, String>> display;

        Subscription(Context context, Consumer<Map<String, String>> display) {
            this.context = context;
            this.display = display;
        }

        Locale locale() { return CompatApi.locale(context.getResources().getConfiguration()); }
    }

    static LaunchableAppCatalog get(Context context) {
        if (instance == null) instance = new LaunchableAppCatalog(context.getApplicationContext());
        return instance;
    }

    private LaunchableAppCatalog(Context app) {
        this.app = app;
        BroadcastReceiver changes = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                for (Entry entry : entries.values()) entry.stale = true;
                entries.clear();
                for (Subscription subscription : subscriptions) load(subscription.context, subscription.locale());
            }
        };
        IntentFilter packages = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addAction(Intent.ACTION_PACKAGE_REPLACED);
        packages.addDataScheme("package");
        register(changes, packages);
        IntentFilter locale = new IntentFilter(Intent.ACTION_LOCALE_CHANGED);
        locale.addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_AVAILABLE);
        locale.addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_UNAVAILABLE);
        register(changes, locale);
    }

    private void register(BroadcastReceiver receiver, IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(receiver, filter);
    }

    Map<String, String> cached(Context context) {
        Entry entry = entries.get(CompatApi.locale(context.getResources().getConfiguration()));
        return entry == null ? null : entry.apps;
    }

    /** A null delivery means enumeration failed. Only a successful snapshot can be cached. */
    Runnable observe(Context context, Consumer<Map<String, String>> display) {
        Subscription subscription = new Subscription(context, display);
        subscriptions.add(subscription);
        load(context, subscription.locale());
        Map<String, String> ready = cached(context);
        if (ready != null) main.post(() -> {
            if (subscriptions.contains(subscription) && cached(context) == ready) display.accept(ready);
        });
        return () -> subscriptions.remove(subscription);
    }

    private void load(Context context, Locale locale) {
        if (entries.containsKey(locale)) return;
        Entry entry = new Entry();
        entries.put(locale, entry);
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        worker.execute(() -> {
            if (entry.stale) return;
            Map<String, String> apps;
            try {
                apps = enumerate(app.createConfigurationContext(configuration), locale);
            } catch (RuntimeException unavailable) {
                Log.w("GenTV.AppCatalog", "Could not list launchable apps", unavailable);
                apps = null;
            }
            Map<String, String> result = apps;
            main.post(() -> {
                // An invalidation may have replaced this lookup while PackageManager was working.
                if (entries.get(locale) != entry) return;
                if (result == null) entries.remove(locale);
                else entry.apps = result;
                for (Subscription subscription : new ArrayList<>(subscriptions)) {
                    if (locale.equals(subscription.locale()) && subscriptions.contains(subscription)) {
                        subscription.display.accept(result);
                    }
                }
            });
        });
    }

    private static Map<String, String> enumerate(Context context, Locale locale) {
        PackageManager packages = context.getPackageManager();
        Map<String, String> labels = new TreeMap<>();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo entry : packages.queryIntentActivities(intent, 0)) {
                if (entry == null || entry.activityInfo == null || !entry.activityInfo.enabled || entry.activityInfo.applicationInfo == null
                        || !entry.activityInfo.applicationInfo.enabled) continue;
                String pkg = entry.activityInfo.packageName;
                if (pkg == null || pkg.isEmpty() || pkg.equals(context.getPackageName()) || labels.containsKey(pkg)) continue;
                try {
                    CharSequence label = entry.loadLabel(packages);
                    labels.put(pkg, label == null || label.length() == 0 ? pkg : label.toString());
                } catch (RuntimeException missingResources) {
                    labels.put(pkg, pkg);
                }
            }
        }
        List<String> sorted = new ArrayList<>(labels.keySet());
        Collator collator = Collator.getInstance(locale);
        Collections.sort(sorted, (a, b) -> collator.compare(labels.get(a), labels.get(b)));
        Map<String, String> apps = new LinkedHashMap<>();
        for (String pkg : sorted) apps.put(pkg, labels.get(pkg));
        return Collections.unmodifiableMap(apps);
    }
}
