package com.gentv.tv;

import android.content.Context;
import android.os.Build;
import android.os.UserManager;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.RequiresApi;

import java.util.List;

/** Delegates every Window callback to its original owner. Only D-pad dispatch is observed. */
final class FocusBoundaryWindowCallback implements Window.Callback {
    private final Window.Callback delegate;
    private final Window window;
    private final Context context;
    private FocusBoundaryMotion.Observer observer;

    FocusBoundaryWindowCallback(Window.Callback delegate, Window window, Context context) {
        this.delegate = delegate;
        this.window = window;
        this.context = context;
    }

    void clear() { if (observer != null) observer.clear(); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (observer == null) {
            // Direct Boot Home can receive keys before credential-protected storage is available.
            if (Build.VERSION.SDK_INT >= 24) {
                UserManager users = CompatApi.service(context, UserManager.class);
                if (users == null || !users.isUserUnlocked()) return delegate.dispatchKeyEvent(event);
            }
            observer = new FocusBoundaryMotion.Observer(window.getDecorView(), context);
        }
        return observer.dispatch(event, delegate::dispatchKeyEvent);
    }
    @Override public boolean dispatchKeyShortcutEvent(KeyEvent event) { return delegate.dispatchKeyShortcutEvent(event); }
    @Override public boolean dispatchTouchEvent(MotionEvent event) { return delegate.dispatchTouchEvent(event); }
    @Override public boolean dispatchTrackballEvent(MotionEvent event) { return delegate.dispatchTrackballEvent(event); }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) { return delegate.dispatchGenericMotionEvent(event); }
    @Override public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
        return delegate.dispatchPopulateAccessibilityEvent(event);
    }
    @Override public View onCreatePanelView(int feature) { return delegate.onCreatePanelView(feature); }
    @Override public boolean onCreatePanelMenu(int feature, Menu menu) { return delegate.onCreatePanelMenu(feature, menu); }
    @Override public boolean onPreparePanel(int feature, View view, Menu menu) { return delegate.onPreparePanel(feature, view, menu); }
    @Override public boolean onMenuOpened(int feature, Menu menu) { return delegate.onMenuOpened(feature, menu); }
    @Override public boolean onMenuItemSelected(int feature, MenuItem item) { return delegate.onMenuItemSelected(feature, item); }
    @Override public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) { delegate.onWindowAttributesChanged(attrs); }
    @Override public void onContentChanged() {
        clear();
        delegate.onContentChanged();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        if (!hasFocus) clear();
        delegate.onWindowFocusChanged(hasFocus);
    }
    @Override public void onAttachedToWindow() { delegate.onAttachedToWindow(); }
    @Override public void onDetachedFromWindow() {
        clear();
        delegate.onDetachedFromWindow();
    }
    @Override public void onPanelClosed(int feature, Menu menu) { delegate.onPanelClosed(feature, menu); }
    @Override public boolean onSearchRequested() { return delegate.onSearchRequested(); }
    @RequiresApi(23)
    @Override public boolean onSearchRequested(SearchEvent event) { return delegate.onSearchRequested(event); }
    @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
        return delegate.onWindowStartingActionMode(callback);
    }
    @RequiresApi(23)
    @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
        return delegate.onWindowStartingActionMode(callback, type);
    }
    @Override public void onActionModeStarted(ActionMode mode) { delegate.onActionModeStarted(mode); }
    @Override public void onActionModeFinished(ActionMode mode) { delegate.onActionModeFinished(mode); }
    @RequiresApi(24)
    @Override public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> groups, Menu menu, int deviceId) {
        delegate.onProvideKeyboardShortcuts(groups, menu, deviceId);
    }
    @RequiresApi(26)
    @Override public void onPointerCaptureChanged(boolean hasCapture) { delegate.onPointerCaptureChanged(hasCapture); }
}
