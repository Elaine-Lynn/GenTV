package com.gentv.tv;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Debug builds only: reports focused views whose focus scale is cut off by an ancestor's clipChildren,
 * clipToPadding or outline clip. Every focus change is checked once its spring settles; send
 * {@code adb shell am broadcast -a com.gentv.tv.FOCUS_AUDIT} to focus each focusable in the focused window in turn.
 * Results are logged under the {@code FocusClip} tag.
 */
public final class FocusClipAudit extends ContentProvider {
    private static final String TAG = "FocusClip";
    private static final String ACTION = "com.gentv.tv.FOCUS_AUDIT";
    private static final long SETTLE_MS = 750;
    private static final float TOLERANCE = 0.75f;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Set<String> reported = new HashSet<>();
    private static final java.util.Map<View, Boolean> hooked = new java.util.WeakHashMap<>();
    private static boolean sweeping;

    @Override public boolean onCreate() {
        Context context = getContext();
        if (context == null) return false;
        Application application = (Application) context.getApplicationContext();
        application.registerActivityLifecycleCallbacks(new Callbacks());
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) {
                sweep();
            }
        };
        // Exported so adb's shell can send it; this provider only exists in debug builds.
        register(application, receiver);
        Log.i(TAG, "installed");
        return true;
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private static void register(Context context, BroadcastReceiver receiver) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, new IntentFilter(ACTION), Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, new IntentFilter(ACTION));
        }
    }

    private static final class Callbacks implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityResumed(Activity activity) {
            View decor = activity.getWindow().getDecorView();
            if (hooked.put(decor, Boolean.TRUE) != null) return;
            decor.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
                if (newFocus == null || sweeping) return;
                handler.postDelayed(() -> {
                    if (newFocus.isFocused() && !check(newFocus, activity.getClass().getSimpleName())) {
                        Log.d(TAG, "ok " + describe(newFocus));
                    }
                }, SETTLE_MS);
            });
        }

        @Override public void onActivityCreated(Activity a, Bundle b) { }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityPaused(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) { }
    }

    /** Focuses every focusable in the window that has focus, checking each after its animation settles. */
    private static void sweep() {
        View root = focusedRoot();
        if (root == null) {
            Log.w(TAG, "sweep: no focused window");
            return;
        }
        ArrayList<View> focusables = root.getFocusables(View.FOCUS_DOWN);
        View original = root.findFocus();
        String window = describe(root) + "/" + root.getContext().getClass().getSimpleName();
        Log.i(TAG, "sweep start " + window + " focusables=" + focusables.size());
        sweeping = true;
        reported.clear();
        step(focusables, 0, original, window, new int[1]);
    }

    private static void step(List<View> focusables, int index, View original, String window, int[] issues) {
        if (index >= focusables.size()) {
            sweeping = false;
            if (original != null && original.getWindowToken() != null) original.requestFocus();
            Log.i(TAG, "sweep done " + window + " checked=" + focusables.size() + " issues=" + issues[0]);
            return;
        }
        View view = focusables.get(index);
        if (view.getWindowToken() != null && view.isShown() && view.requestFocus()) {
            handler.postDelayed(() -> {
                if (view.isFocused() && check(view, window)) issues[0]++;
                step(focusables, index + 1, original, window, issues);
            }, SETTLE_MS);
        } else {
            handler.post(() -> step(focusables, index + 1, original, window, issues));
        }
    }

    /** Returns true when an ancestor clips the view's drawn (scaled) rectangle. */
    private static boolean check(View view, String where) {
        RectF rect = new RectF(0, 0, view.getWidth(), view.getHeight());
        if (rect.isEmpty()) return false;
        Matrix matrix = view.getMatrix();
        if (!matrix.isIdentity()) matrix.mapRect(rect);
        rect.offset(view.getLeft(), view.getTop());
        boolean clipped = false;
        ViewParent parentNode = view.getParent();
        StringBuilder report = new StringBuilder();
        while (parentNode instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) parentNode;
            rect.offset(-parent.getScrollX(), -parent.getScrollY());
            int w = parent.getWidth();
            int h = parent.getHeight();
            if (Build.VERSION.SDK_INT >= 18 && parent.getClipChildren()) {
                clipped |= overflow(report, "clipChildren", parent, rect, 0, 0, w, h);
            }
            boolean hasPadding = parent.getPaddingLeft() != 0 || parent.getPaddingTop() != 0
                    || parent.getPaddingRight() != 0 || parent.getPaddingBottom() != 0;
            if (Build.VERSION.SDK_INT >= 21 && hasPadding && parent.getClipToPadding()) {
                clipped |= overflow(report, "clipToPadding", parent, rect, parent.getPaddingLeft(),
                        parent.getPaddingTop(), w - parent.getPaddingRight(), h - parent.getPaddingBottom());
            }
            android.graphics.Rect bounds = Build.VERSION.SDK_INT >= 18 ? parent.getClipBounds() : null;
            if (bounds != null) {
                clipped |= overflow(report, "clipBounds", parent, rect, bounds.left - parent.getScrollX(),
                        bounds.top - parent.getScrollY(), bounds.right - parent.getScrollX(),
                        bounds.bottom - parent.getScrollY());
            }
            if (Build.VERSION.SDK_INT >= 21 && parent.getClipToOutline()) {
                clipped |= overflow(report, "clipToOutline", parent, rect, 0, 0, w, h);
            }
            Matrix parentMatrix = parent.getMatrix();
            if (!parentMatrix.isIdentity()) parentMatrix.mapRect(rect);
            rect.offset(parent.getLeft(), parent.getTop());
            parentNode = parent.getParent();
        }
        if (!clipped) return false;
        String key = where + "|" + describe(view);
        if (!reported.add(key)) return true;
        Log.w(TAG, where + " FOCUS " + describe(view) + " scale=" + view.getScaleX()
                + " path=" + path(view) + report);
        return true;
    }

    private static boolean overflow(StringBuilder report, String kind, ViewGroup parent, RectF rect,
                                    float left, float top, float right, float bottom) {
        float l = left - rect.left;
        float t = top - rect.top;
        float r = rect.right - right;
        float b = rect.bottom - bottom;
        if (l <= TOLERANCE && t <= TOLERANCE && r <= TOLERANCE && b <= TOLERANCE) return false;
        report.append("\n    CLIPPED by ").append(kind).append(" of ").append(describe(parent))
                .append(" overflow L=").append(Math.round(Math.max(0, l)))
                .append(" T=").append(Math.round(Math.max(0, t)))
                .append(" R=").append(Math.round(Math.max(0, r)))
                .append(" B=").append(Math.round(Math.max(0, b)));
        return true;
    }

    private static String path(View view) {
        StringBuilder path = new StringBuilder();
        ViewParent node = view.getParent();
        int depth = 0;
        while (node instanceof View && depth++ < 6) {
            path.append(" < ").append(describe((View) node));
            node = node.getParent();
        }
        return path.toString();
    }

    private static String describe(View view) {
        StringBuilder text = new StringBuilder(view.getClass().getSimpleName());
        if (view.getId() != View.NO_ID) {
            try {
                text.append('#').append(view.getResources().getResourceEntryName(view.getId()));
            } catch (Exception ignored) {
                text.append('#').append(view.getId());
            }
        }
        CharSequence label = view instanceof TextView ? ((TextView) view).getText() : null;
        if (label == null || label.length() == 0) label = view.getContentDescription();
        if (label != null && label.length() > 0) {
            String value = label.toString().replace('\n', ' ');
            text.append("\"").append(value.length() > 24 ? value.substring(0, 24) : value).append('"');
        }
        text.append('[').append(view.getWidth()).append('x').append(view.getHeight()).append(']');
        return text.toString();
    }

    @SuppressWarnings("unchecked")
    private static View focusedRoot() {
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Object instance = global.getMethod("getInstance").invoke(null);
            Field field = global.getDeclaredField("mViews");
            field.setAccessible(true);
            List<View> views = (List<View>) field.get(instance);
            for (int i = views.size() - 1; i >= 0; i--) {
                if (views.get(i).hasWindowFocus()) return views.get(i);
            }
        } catch (Exception error) {
            Log.w(TAG, "window lookup failed", error);
        }
        return null;
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
