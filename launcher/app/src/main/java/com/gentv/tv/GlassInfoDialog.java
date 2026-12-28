package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shared glass sheet for launcher-owned information and confirmation prompts. */
final class GlassInfoDialog {
    static final float TITLE_SP = 17.5f;
    static final float BODY_SP = 13.5f;
    static final float ACTION_SP = 14f;

    private GlassInfoDialog() {}

    interface Action { void run(Dialog dialog); }
    enum InitialAction { CONFIRM, CANCEL }
    enum Size {
        STANDARD(380, 0, 42), COMPACT(320, 84, 36);

        final int widthDp, actionWidthDp, actionHeightDp;

        Size(int widthDp, int actionWidthDp, int actionHeightDp) {
            this.widthDp = widthDp;
            this.actionWidthDp = actionWidthDp;
            this.actionHeightDp = actionHeightDp;
        }
    }

    static Dialog create(Activity activity, int titleRes, CharSequence message,
                         int primaryRes, Runnable primaryAction, int secondaryRes, Runnable secondaryAction) {
        return create(activity, titleRes, message, primaryRes, primaryAction, secondaryRes, secondaryAction, null);
    }

    static Dialog create(Activity activity, int titleRes, CharSequence message,
                         int primaryRes, Runnable primaryAction, int secondaryRes, Runnable secondaryAction, View input) {
        return create(activity, activity.getText(titleRes), message, primaryRes, dismissThen(primaryAction),
                secondaryRes, secondaryAction, input, false, false, InitialAction.CONFIRM, input, Size.STANDARD, 1f);
    }

    static Dialog createConfirmation(Activity activity, int titleRes, CharSequence message,
                                     int confirmRes, Runnable confirmAction) {
        return createDestructive(activity, titleRes, message, confirmRes, confirmAction, android.R.string.cancel);
    }

    static Dialog createDestructive(Activity activity, int titleRes, CharSequence message,
                                    int confirmRes, Runnable confirmAction, int cancelRes) {
        return confirm(activity, activity.getText(titleRes), message, confirmRes, cancelRes, true,
                InitialAction.CANCEL, dismissThen(confirmAction));
    }

    static Dialog confirm(Activity activity, CharSequence title, CharSequence message, int confirmRes,
                          int cancelRes, boolean destructive, InitialAction initialAction, Action confirm) {
        return create(activity, title, message, confirmRes, confirm, cancelRes, null, null,
                false, destructive, initialAction, null, Size.STANDARD, 1f);
    }

    static Dialog confirmCompact(Activity activity, CharSequence title, CharSequence message, int confirmRes,
                                 int cancelRes, boolean destructive, float scale, Action confirm) {
        return create(activity, title, message, confirmRes, confirm, cancelRes, null, null,
                false, destructive, InitialAction.CANCEL, null, Size.COMPACT, scale);
    }

    static Dialog createWithControl(Activity activity, int titleRes, View control, View initialFocus, int primaryRes,
                                    int secondaryRes, Runnable secondaryAction) {
        return create(activity, activity.getText(titleRes), null, primaryRes, dismissThen(null),
                secondaryRes, secondaryAction, control, false, false, InitialAction.CONFIRM, initialFocus, Size.STANDARD, 1f);
    }

    static Dialog createWaiting(Activity activity, int titleRes, CharSequence message, int cancelRes) {
        float density = activity.getResources().getDisplayMetrics().density;
        FrameLayout busy = new FrameLayout(activity);
        busy.setMinimumHeight(dp(density, 32));
        ProgressBar spinner = new ProgressBar(activity, null, android.R.attr.progressBarStyleSmall);
        spinner.getIndeterminateDrawable().mutate().setColorFilter(0xff9fcefa, android.graphics.PorterDuff.Mode.SRC_IN);
        busy.addView(spinner, new FrameLayout.LayoutParams(dp(density, 28), dp(density, 28), Gravity.CENTER));
        return create(activity, activity.getText(titleRes), message, cancelRes, dismissThen(null),
                0, null, busy, true, false, InitialAction.CONFIRM, null, Size.STANDARD, 1f);
    }

    static Action dismissThen(Runnable action) {
        return dialog -> {
            dialog.dismiss();
            if (action != null) action.run();
        };
    }

    static boolean startsOnCancel(InitialAction initialAction, boolean hasCancel) {
        return initialAction == InitialAction.CANCEL && hasCancel;
    }

    private static Dialog create(Activity activity, CharSequence heading, CharSequence message,
                                 int primaryRes, Action primaryAction, int secondaryRes, Runnable secondaryAction,
                                 View input, boolean waitBeforeCancel, boolean destructive, InitialAction initialAction,
                                 View focusControl, Size size, float scale) {
        float displayDensity = activity.getResources().getDisplayMetrics().density;
        float density = displayDensity * scale;
        boolean compact = size == Size.COMPACT;
        TvDialog dialog = new TvDialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setClipChildren(false);
        container.setClipToPadding(false);
        container.setPadding(dp(density, 24), dp(density, 24), dp(density, 24), dp(density, 20));

        TextView title = new TextView(activity);
        title.setText(heading);
        title.setTextColor(QuickSettingsGlass.WHITE);
        title.setTextSize(TITLE_SP * scale);
        title.setTypeface(UiFont.get(activity, R.string.font_medium));
        title.setGravity(Gravity.START);
        add(container, title, density, 0);

        if (!TextUtils.isEmpty(message)) {
            TextView body = new TextView(activity);
            body.setText(message);
            body.setTextColor(0xCCFFFFFF);
            body.setTextSize(BODY_SP * scale);
            body.setTypeface(UiFont.get(activity, R.string.font_regular));
            body.setLineSpacing(3 * density, 1f);
            body.setGravity(Gravity.START);
            int limit = activity.getResources().getDisplayMetrics().heightPixels / 3;
            ScrollView scroll = new ScrollView(activity) {
                @Override protected void onMeasure(int width, int height) {
                    super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
                    setFocusable(body.getMeasuredHeight() > getMeasuredHeight());
                }
            };
            scroll.addView(body);
            add(container, scroll, density, compact ? 8 : 10);
        }
        if (input != null) add(container, input, density, 14);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        actions.setClipChildren(false);
        actions.setClipToPadding(false);
        add(container, actions, density, 20);
        if (compact) actions.setGravity(Gravity.END);
        int actionWidth = dp(density, size.actionWidthDp);
        int actionHeight = dp(density, size.actionHeightDp);
        float actionWeight = compact ? 0f : 1f;

        TextView secondary = null;
        if (secondaryRes != 0) {
            secondary = button(activity, secondaryRes, false, false, density, scale);
            secondary.setOnClickListener(v -> dismissThen(secondaryAction).run(dialog));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(actionWidth, actionHeight, actionWeight);
            params.rightMargin = dp(density, compact ? 8 : 10);
            actions.addView(secondary, params);
        }
        TextView primary = button(activity, primaryRes, destructive, true, density, scale);
        primary.setOnClickListener(v -> primaryAction.run(dialog));
        actions.addView(primary, new LinearLayout.LayoutParams(actionWidth, actionHeight, actionWeight));
        if (secondary != null) {
            primary.setNextFocusLeftId(secondary.getId());
            secondary.setNextFocusRightId(primary.getId());
        }
        dialog.setGlassContent(container);
        int available = activity.getResources().getDisplayMetrics().widthPixels - dp(displayDensity, 48);
        DialogMotion.configure(dialog, Math.min(available, dp(density, size.widthDp)), ViewGroup.LayoutParams.WRAP_CONTENT, .42f);
        View actionFocus = startsOnCancel(initialAction, secondary != null) ? secondary : primary;
        View initialFocus = focusControl != null ? focusControl : actionFocus;
        dialog.setOnShowListener(d -> {
            initialFocus.requestFocusFromTouch();
            if (waitBeforeCancel) deferCancel(dialog, container, primary, primaryRes);
        });
        return dialog;
    }

    /** Absorb accidental Back/OK presses initially; the ADB result may still close the sheet immediately. */
    private static void deferCancel(Dialog dialog, View container, TextView button, int cancelRes) {
        final long unlockAt = android.os.SystemClock.uptimeMillis() + 3000;
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        button.setEnabled(false);
        button.setAlpha(.55f);
        Runnable countdown = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                long remaining = unlockAt - android.os.SystemClock.uptimeMillis();
                if (remaining <= 0) {
                    button.setText(cancelRes);
                    button.setEnabled(true);
                    button.setAlpha(1f);
                    dialog.setCancelable(true);
                    button.requestFocusFromTouch();
                } else {
                    button.setText(container.getContext().getString(R.string.adb_wait_countdown, (remaining + 999) / 1000));
                    container.postDelayed(this, Math.min(1000, remaining));
                }
            }
        };
        container.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) {
                view.removeCallbacks(countdown);
                view.removeOnAttachStateChangeListener(this);
            }
        });
        countdown.run();
    }

    private static void add(LinearLayout parent, View child, float density, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(density, top);
        parent.addView(child, params);
    }

    private static TextView button(Activity activity, int label, boolean destructive, boolean emphasized,
                                   float density, float scale) {
        TextView view = new TextView(activity);
        view.setId(View.generateViewId());
        view.setText(label);
        view.setTextSize(ACTION_SP * scale);
        view.setTypeface(UiFont.get(activity, R.string.font_medium));
        view.setGravity(Gravity.CENTER);
        view.setMaxLines(2);
        view.setEllipsize(TextUtils.TruncateAt.END);
        int side = dp(density, 8);
        view.setPadding(side, 0, side, 0);
        view.setFocusable(true);
        view.setClickable(true);
        QuickSettingsGlass.action(view, destructive, emphasized);
        return view;
    }

    static int dp(float density, int size) { return Math.round(density * size); }
}
