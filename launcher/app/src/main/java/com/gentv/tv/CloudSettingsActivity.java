package com.gentv.tv;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.text.LineBreaker;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.widget.*;
import android.content.*;
import android.content.pm.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import org.json.JSONObject;

/**
 * Software update, in the Control Center's glass. Opening it checks for an update straight away.
 */
public final class CloudSettingsActivity extends Activity {
    static final String EXTRA_AUTOMATIC_CHECK = "check";
    static final String EXTRA_FOCUS_TEST = "com.gentv.tv.updateFocusTest";
    private static final int BLUE = 0xFF8CC6FF;
    private static final int NOTES_SURFACE = 0xFF2A3039;
    /** Serializes downloads and installation work. Manifest checks own a separate cancellable task. */
    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor();
    private UpdateCheck updateCheck;
    private FrameLayout cardFrame;
    private QuickSettingsGlass.GlassSurfaceDrawable cardGlass;
    private LinearLayout sheet;
    private UpdateCheckCard checking;
    private ProgressBar progress;
    private TextView headline;
    private TextView detail;
    private TextView versionPath;
    private View columnDivider;
    private FrameLayout releaseNotesPanel;
    private NotesScrollView releaseNotesScroll;
    private TextView releaseNotesBody;
    private TextView releaseNotesHint;
    private View notesTopFade;
    private View notesBottomFade;
    private LinearLayout actions;
    private Button primary;
    private Button later;
    /** "Don't remind me about this version": offered by an automatic standard-level prompt only. */
    private Button skip;
    private boolean mandatory;
    private boolean motion;
    private final InstallHandoff installHandoff = new InstallHandoff();
    private boolean installing;
    private UpdatePackage installTarget;

    @Override protected void onResume() {
        super.onResume();
        installHandoff.resume();
    }

    @Override protected void onPause() {
        installHandoff.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        cancelCheck();
        removeCheckingCard();
        installHandoff.close();
        super.onDestroy();
    }

    private void mandatory(boolean required) {
        mandatory = required;
        later.setVisibility(required ? View.GONE : View.VISIBLE);
        if (checking != null) checking.setCancelVisible(!required);
    }

    @Override public void onBackPressed() {
        if (mandatory && !TvCloud.required(this)) mandatory(false);
        if (mandatory) Toast.makeText(this, R.string.cloud_required, Toast.LENGTH_SHORT).show();
        else finish();
    }

    @Override public void finish() {
        cancelCheck();
        super.finish();
    }

    private void cancelCheck() {
        UpdateCheck request = updateCheck;
        updateCheck = null;
        if (request != null) request.cancel();
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private TextView text(float sp, int color, boolean medium) {
        TextView view = new TextView(this);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setGravity(Gravity.START);
        view.setIncludeFontPadding(false);
        view.setTypeface(UiFont.get(this, medium ? R.string.font_medium : R.string.font_regular));
        return view;
    }

    private Button action(boolean emphasized) {
        Button button = ShareCodeEntryView.button(this, UiFont.get(this, R.string.font_medium), "", 14.5f, dp(22), () -> { });
        QuickSettingsGlass.action(button, false, emphasized);
        button.setPadding(dp(10), 0, dp(10), 0);
        return button;
    }

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(LauncherLocale.wrap(base)); }

    @Override public void onCreate(Bundle state) {
        CompatApi.releaseOrientation(this);
        super.onCreate(state);
        if (!TvCloud.mayShowUpdate(this, automaticCheck())) {
            QuickSettingsGlass.takeUnderlay(this);
            finish();
            return;
        }
        Config appearance = Config.load(this);
        motion = appearance.animations && !appearance.reducedMotion;
        FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(0x7005070C);
        backdrop.setPadding(dp(20), dp(18), dp(20), dp(18));
        backdrop.setClipToPadding(false);
        backdrop.setOnClickListener(v -> { if (!mandatory) finish(); });
        backdrop.setFocusable(false);

        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        boolean compactHeight = screenHeight <= dp(480);
        int verticalPadding = dp(compactHeight ? 18 : 26);
        sheet = new LinearLayout(this);
        // The decision buttons always sit to the left of the notes, including in RTL locales.
        sheet.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        sheet.setPadding(dp(compactHeight ? 22 : 30), verticalPadding,
                dp(compactHeight ? 22 : 30), verticalPadding);
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);
        cardFrame = new FrameLayout(this);
        cardFrame.setClipChildren(false);
        cardFrame.setClipToPadding(false);
        cardGlass = QuickSettingsGlass.localSurface(cardFrame, R.dimen.glass_panel_corner_radius);
        cardFrame.setBackground(cardGlass);
        new DialogBackdrop(cardFrame, cardGlass, QuickSettingsGlass.takeUnderlay(this), null, null);
        CompatApi.elevation(cardFrame, dp(18));
        cardFrame.setOnClickListener(v -> { });
        cardFrame.setFocusable(false);
        cardFrame.addView(sheet, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        LinearLayout decision = new LinearLayout(this);
        decision.setOrientation(LinearLayout.VERTICAL);
        decision.setGravity(Gravity.CENTER);
        decision.setClipChildren(false);
        decision.setClipToPadding(false);
        sheet.addView(decision, new LinearLayout.LayoutParams(0, MATCH_PARENT, 2f));
        addHeader(decision, compactHeight);
        addActions(decision, compactHeight);

        columnDivider = new View(this);
        columnDivider.setBackgroundColor(0x1FFFFFFF);
        columnDivider.setVisibility(View.GONE);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(dp(1), MATCH_PARENT);
        dividerParams.setMargins(dp(compactHeight ? 14 : 21), 0, dp(compactHeight ? 14 : 23), 0);
        sheet.addView(columnDivider, dividerParams);
        int notesHeight = Math.min(dp(360), screenHeight - backdrop.getPaddingTop()
                - backdrop.getPaddingBottom() - 2 * verticalPadding);
        addReleaseNotes(sheet, notesHeight);

        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                int preferred = dp(checking != null ? UpdateCheckCard.WIDTH_DP
                        : releaseNotesPanel.getVisibility() == View.VISIBLE ? 800 : 460);
                int available = MeasureSpec.getMode(width) == MeasureSpec.UNSPECIFIED
                        ? preferred : Math.min(preferred, MeasureSpec.getSize(width));
                super.onMeasure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY), height);
            }
        };
        scroll.setFocusable(false);
        scroll.setClipChildren(false);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        scroll.addView(cardFrame);
        backdrop.addView(scroll, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER));

        setContentView(backdrop);
        WallpaperBackdrop.applyOverlay(this, findViewById(android.R.id.content));
        mandatory(TvCloud.required(this));
        if (state == null) DialogMotion.enter(cardFrame);
        boolean focusTest = BuildConfig.DEBUG && getIntent().getBooleanExtra(EXTRA_FOCUS_TEST, false);
        UpdatePackage pending = UpdatePackage.pending(this);
        if (focusTest || !TvCloud.enabled()) {
            settle(getString(R.string.update_unconfigured_title),
                    getString(R.string.cloud_unconfigured));
            offer(R.string.update_done, this::finish);
        } else if (!mandatory && !automaticCheck() && pending.matchesPolicy(this)) {
            // Manual, optional updates can still resume a download offline.
            showReady(pending);
        } else {
            // Opening the page is the request: check straight away.
            check();
        }
    }

    private void addHeader(LinearLayout decision, boolean compactHeight) {
        headline = text(23, ShareCodeEntryView.INK_LIGHT, true);
        headline.setGravity(Gravity.CENTER);
        headline.setTypeface(headline.getTypeface(), Typeface.BOLD);
        headline.setLineSpacing(dp(2), 1.08f);
        if (Build.VERSION.SDK_INT >= 29) headline.setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED);
        decision.addView(headline, spaced(0));

        versionPath = text(12, BLUE, true);
        versionPath.setGravity(Gravity.CENTER);
        versionPath.setTextDirection(View.TEXT_DIRECTION_LTR);
        versionPath.setPadding(dp(12), dp(5), dp(12), dp(5));
        versionPath.setBackground(ShareCodeEntryView.surface(dp(14), 0x248CC6FF, dp(1), 0x408CC6FF));
        versionPath.setVisibility(View.GONE);
        LinearLayout.LayoutParams versionParams = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        versionParams.topMargin = dp(compactHeight ? 7 : 12);
        decision.addView(versionPath, versionParams);

        detail = text(13, ShareCodeEntryView.INK_MUTED, false);
        detail.setGravity(Gravity.CENTER);
        detail.setLineSpacing(dp(2), 1.12f);
        decision.addView(detail, spaced(compactHeight ? 8 : 12));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressDrawable(getResources().getDrawable(R.drawable.share_code_download_track).mutate());
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams track = new LinearLayout.LayoutParams(MATCH_PARENT, dp(6));
        track.topMargin = dp(14);
        decision.addView(progress, track);
    }

    private void addActions(LinearLayout decision, boolean compactHeight) {
        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER_HORIZONTAL);
        actions.setClipChildren(false);
        actions.setClipToPadding(false);
        decision.addView(actions, spaced(compactHeight ? 14 : 22));

        primary = action(true);
        primary.setMinimumHeight(dp(compactHeight ? 38 : 44));
        primary.setPadding(dp(10), dp(8), dp(10), dp(8));
        actions.addView(primary, spaced(0));
        later = action(false);
        later.setMinimumHeight(primary.getMinimumHeight());
        later.setPadding(dp(10), dp(8), dp(10), dp(8));
        later.setText(R.string.cloud_later);
        later.setOnClickListener(v -> finish());
        actions.addView(later, spaced(8));

        skip = ShareCodeEntryView.button(this, UiFont.get(this, R.string.font_regular), getString(R.string.update_skip_version),
                13f, dp(17), () -> { });
        skip.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {}}, new int[]{0xFF131A26, ShareCodeEntryView.INK_MUTED}));
        StateListDrawable quiet = new StateListDrawable();
        quiet.addState(new int[]{android.R.attr.state_focused}, ShareCodeEntryView.surface(dp(17), ShareCodeEntryView.FOCUS_WHITE, 0, 0));
        quiet.addState(new int[]{android.R.attr.state_pressed}, ShareCodeEntryView.surface(dp(17), 0x448CC6FF, 0, 0));
        quiet.addState(new int[]{}, ShareCodeEntryView.surface(dp(17), 0x00000000, 0, 0));
        skip.setBackground(quiet);
        skip.setPadding(dp(12), dp(7), dp(12), dp(7));
        skip.setVisibility(View.GONE);
        LinearLayout.LayoutParams skipParams = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        skipParams.topMargin = dp(5);
        actions.addView(skip, skipParams);

        primary.setOnKeyListener(this::navigateDecision);
        later.setOnKeyListener(this::navigateDecision);
        skip.setOnKeyListener(this::navigateDecision);
    }

    private void addReleaseNotes(LinearLayout sheet, int preferredHeight) {
        int radius = dp(18);
        releaseNotesPanel = new FrameLayout(this);
        releaseNotesPanel.setMinimumHeight(preferredHeight);
        releaseNotesPanel.setVisibility(View.GONE);
        releaseNotesPanel.setBackground(ShareCodeEntryView.surface(radius, NOTES_SURFACE, 0, 0));
        sheet.addView(releaseNotesPanel, new LinearLayout.LayoutParams(0, MATCH_PARENT, 3f));

        LinearLayout notesColumn = new LinearLayout(this);
        notesColumn.setOrientation(LinearLayout.VERTICAL);
        releaseNotesPanel.addView(notesColumn, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));

        LinearLayout labels = new LinearLayout(this);
        labels.setGravity(Gravity.CENTER_VERTICAL);
        labels.setPadding(dp(18), dp(15), dp(16), dp(8));
        notesColumn.addView(labels, spaced(0));
        TextView heading = text(16, ShareCodeEntryView.INK_LIGHT, true);
        heading.setText(R.string.update_release_notes);
        labels.addView(heading, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
        releaseNotesHint = text(12, ShareCodeEntryView.INK_MUTED, false);
        releaseNotesHint.setGravity(Gravity.END);
        releaseNotesHint.setText(R.string.update_notes_scroll_hint);
        // Use the same height for short notes and either hint so the viewport does not change on focus.
        releaseNotesHint.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        hintParams.leftMargin = dp(8);
        labels.addView(releaseNotesHint, hintParams);

        FrameLayout inset = new FrameLayout(this);
        notesColumn.addView(inset, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f));
        Drawable focusRing = ShareCodeEntryView.surface(radius, 0x00000000, dp(2), 0xFFB9DBFF);

        int limit = Math.max(dp(40), preferredHeight - dp(45));
        releaseNotesScroll = new NotesScrollView(this, limit, this::updateNotesFades);
        releaseNotesScroll.setId(View.generateViewId());
        releaseNotesScroll.setFocusable(false);
        releaseNotesScroll.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        releaseNotesScroll.setVerticalScrollBarEnabled(false);
        releaseNotesScroll.setScrollbarFadingEnabled(false);
        releaseNotesScroll.setVerticalScrollbarPosition(View.SCROLLBAR_POSITION_RIGHT);
        releaseNotesScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        releaseNotesScroll.setPadding(dp(8), dp(4), dp(10), dp(11));
        releaseNotesScroll.setClipToPadding(false);
        releaseNotesScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        if (Build.VERSION.SDK_INT >= 29) {
            GradientDrawable thumb = ShareCodeEntryView.surface(dp(2), 0x7AE1E9F3, 0, 0);
            thumb.setSize(dp(3), dp(3));
            releaseNotesScroll.setVerticalScrollbarThumbDrawable(thumb);
        }
        releaseNotesScroll.setVerticalFadingEdgeEnabled(false);
        CompatApi.disableDefaultFocusHighlight(releaseNotesScroll);
        releaseNotesScroll.setOnFocusChangeListener((view, focused) -> {
            if (!focused) releaseNotesScroll.stopStep();
            releaseNotesPanel.setForeground(focused ? focusRing : null);
            releaseNotesHint.setText(focused ? R.string.update_notes_scroll_focused_hint : R.string.update_notes_scroll_hint);
            releaseNotesHint.setTextColor(focused ? 0xFFB9DBFF : ShareCodeEntryView.INK_MUTED);
        });
        releaseNotesScroll.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            setReleaseNotesFocusable(releaseNotesScroll.maxScroll() > 0);
            updateNotesFades();
        });
        releaseNotesScroll.setOnKeyListener(this::navigateReleaseNotes);

        releaseNotesBody = text(15f, ShareCodeEntryView.INK_SOFT, false);
        releaseNotesBody.setFocusable(false);
        releaseNotesBody.setLineSpacing(0, 1.35f);
        releaseNotesBody.setPadding(dp(10), dp(6), dp(10), dp(10));
        releaseNotesScroll.addView(releaseNotesBody, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        inset.addView(releaseNotesScroll, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        notesTopFade = addNotesFade(inset, true, 0);
        notesBottomFade = addNotesFade(inset, false, radius);
    }

    private View addNotesFade(FrameLayout inset, boolean top, int radius) {
        GradientDrawable fade = new GradientDrawable(top ? GradientDrawable.Orientation.TOP_BOTTOM
                : GradientDrawable.Orientation.BOTTOM_TOP, new int[]{NOTES_SURFACE, NOTES_SURFACE, NOTES_SURFACE & 0x00FFFFFF});
        float topRadius = top ? radius : 0;
        float bottomRadius = top ? 0 : radius;
        fade.setCornerRadii(new float[]{topRadius, topRadius, topRadius, topRadius,
                bottomRadius, bottomRadius, bottomRadius, bottomRadius});
        View overlay = new View(this);
        overlay.setBackground(fade);
        overlay.setVisibility(View.INVISIBLE);
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        inset.addView(overlay, new FrameLayout.LayoutParams(MATCH_PARENT, dp(26), top ? Gravity.TOP : Gravity.BOTTOM));
        return overlay;
    }

    private void updateNotesFades() {
        int y = releaseNotesScroll.getScrollY();
        notesTopFade.setVisibility(y > 0 ? View.VISIBLE : View.INVISIBLE);
        notesBottomFade.setVisibility(y < releaseNotesScroll.maxScroll() ? View.VISIBLE : View.INVISIBLE);
    }

    private boolean navigateDecision(View button, int key, KeyEvent event) {
        if (key != KeyEvent.KEYCODE_DPAD_RIGHT && key != KeyEvent.KEYCODE_DPAD_UP
                && key != KeyEvent.KEYCODE_DPAD_DOWN && key != KeyEvent.KEYCODE_DPAD_LEFT) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT && button != skip && releaseNotesScroll.isFocusable()) {
            releaseNotesScroll.focusAtCurrentScroll();
            return true;
        }
        View target = null;
        if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (button == primary && later.isShown()) target = later;
            else if (button != skip && skip.isShown()) target = skip;
        } else if (key == KeyEvent.KEYCODE_DPAD_UP) {
            if (button == skip && later.isShown()) target = later;
            else if (button != primary && primary.isShown()) target = primary;
        }
        if (target == null) return FocusBoundaryMotion.atBoundary();
        target.requestFocus();
        return true;
    }

    private boolean navigateReleaseNotes(View view, int key, KeyEvent event) {
        if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN
                && key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (key == KeyEvent.KEYCODE_DPAD_LEFT) {
            primary.requestFocus();
        } else if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            int step = key == KeyEvent.KEYCODE_DPAD_UP ? -dp(56) : dp(56);
            if (!releaseNotesScroll.canScrollVertically(Integer.signum(step))) FocusBoundaryMotion.atBoundary();
            releaseNotesScroll.stepBy(step, motion);
        } else FocusBoundaryMotion.atBoundary();
        return true;
    }

    private void setReleaseNotesFocusable(boolean scrollable) {
        if (!scrollable && releaseNotesScroll.hasFocus()) primary.requestFocus();
        releaseNotesScroll.setFocusableInTouchMode(scrollable);
        releaseNotesScroll.setFocusable(scrollable);
        releaseNotesScroll.setVerticalScrollBarEnabled(scrollable);
        releaseNotesHint.setVisibility(scrollable ? View.VISIBLE : View.INVISIBLE);
        int right = scrollable ? releaseNotesScroll.getId() : View.NO_ID;
        primary.setNextFocusRightId(right);
        later.setNextFocusRightId(right);
    }

    private void setDualColumn(boolean hasNotes) {
        int visibility = hasNotes ? View.VISIBLE : View.GONE;
        releaseNotesPanel.setVisibility(visibility);
        columnDivider.setVisibility(visibility);
        headline.setTextSize(hasNotes ? 27 : 23);
    }

    private void clearReleaseNotes() {
        if (releaseNotesPanel.getVisibility() == View.GONE) return;
        setReleaseNotesFocusable(false);
        releaseNotesBody.setText("");
        releaseNotesScroll.resetPosition();
        setDualColumn(false);
    }

    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.topMargin = dp(top);
        return params;
    }

    private static final class NotesScrollView extends ScrollView {
        private final int heightLimit;
        private final Runnable onScroll;
        private ValueAnimator stepAnimation;
        private int stepTarget;

        NotesScrollView(Context context, int heightLimit, Runnable onScroll) {
            super(context);
            this.heightLimit = heightLimit;
            this.onScroll = onScroll;
        }

        @Override protected void onMeasure(int width, int height) {
            if (MeasureSpec.getMode(height) == MeasureSpec.EXACTLY) {
                super.onMeasure(width, height);
                return;
            }
            int limit = MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED
                    ? heightLimit : Math.min(heightLimit, MeasureSpec.getSize(height));
            super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
        }

        @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
            super.onScrollChanged(x, y, oldX, oldY);
            onScroll.run();
        }

        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
            // The child is a single, non-focusable text block. Revealing its rect can jump to its end.
            return 0;
        }

        boolean focusAtCurrentScroll() {
            int y = getScrollY();
            // Enter the viewport directly, bypassing the platform's directional focus reveal.
            if (!requestFocus(View.FOCUS_FORWARD)) return false;
            scrollTo(0, y);
            return true;
        }

        int maxScroll() {
            int viewport = getHeight() - getPaddingTop() - getPaddingBottom();
            return Math.max(0, getChildAt(0).getHeight() - viewport);
        }

        void stepBy(int distance, boolean animate) {
            int y = getScrollY();
            boolean continuing = stepAnimation != null && stepAnimation.isRunning() && (stepTarget > y) == (distance > 0);
            int from = continuing ? stepTarget : y;
            int target = Math.max(0, Math.min(maxScroll(), from + distance));
            if (continuing && target == stepTarget) return;
            stopStep();
            stepTarget = target;
            if (!animate || Math.abs(stepTarget - y) <= 1) {
                scrollTo(0, stepTarget);
                return;
            }
            stepAnimation = ValueAnimator.ofInt(y, stepTarget);
            stepAnimation.setDuration(150);
            stepAnimation.setInterpolator(CompatApi.easeOut());
            stepAnimation.addUpdateListener(frame -> scrollTo(0, (Integer) frame.getAnimatedValue()));
            stepAnimation.start();
        }

        void stopStep() {
            if (stepAnimation == null) return;
            stepAnimation.cancel();
            stepAnimation = null;
        }

        void resetPosition() {
            stopStep();
            scrollTo(0, 0);
        }

        @Override protected void onDetachedFromWindow() {
            stopStep();
            super.onDetachedFromWindow();
        }
    }

    private void settle(String title, String body) {
        if (isFinishing() || isDestroyed()) return;
        removeCheckingCard();
        clearReleaseNotes();
        versionPath.setVisibility(View.GONE);
        skip.setVisibility(View.GONE);
        progress.setIndeterminate(false);
        progress.setProgress(0);
        progress.setVisibility(View.GONE);
        headline.setText(title);
        detail.setText(body);
    }

    private void working(String title, String body) {
        clearReleaseNotes();
        versionPath.setVisibility(View.GONE);
        progress.setIndeterminate(true);
        progress.setVisibility(View.VISIBLE);
        headline.setText(title);
        detail.setText(body);
        primary.setVisibility(View.GONE);
        skip.setVisibility(View.GONE);
        actions.setVisibility(later.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE);
        if (later.getVisibility() == View.VISIBLE) later.requestFocusFromTouch();
    }

    private void showCheckingCard() {
        if (checking != null) return;
        checking = new UpdateCheckCard(this, motion, this::finish);
        checking.setCancelVisible(!mandatory);
        sheet.setVisibility(View.GONE);
        cardGlass.setCornerRadius(dp(UpdateCheckCard.CORNER_DP));
        cardFrame.addView(checking, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        checking.focusCancel();
    }

    private void removeCheckingCard() {
        if (checking == null) return;
        cardFrame.removeView(checking);
        checking = null;
        cardGlass.setCornerRadius(getResources().getDimension(R.dimen.glass_panel_corner_radius));
        sheet.setVisibility(View.VISIBLE);
    }

    /** The state's main action; "later" stays beside it unless the update is required. */
    private void offer(int label, Runnable run) {
        if (isFinishing() || isDestroyed()) return;
        primary.setText(label);
        primary.setOnClickListener(v -> run.run());
        actions.setVisibility(View.VISIBLE);
        primary.setVisibility(View.VISIBLE);
        primary.requestFocusFromTouch();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && checking != null) {
            checking.focusCancel();
            return;
        }
        if (!focused || primary == null || primary.hasFocus() || later.hasFocus() || skip.hasFocus()
                || releaseNotesScroll.hasFocus()) return;
        if (primary.getVisibility() == View.VISIBLE) primary.requestFocusFromTouch();
        else if (later.getVisibility() == View.VISIBLE) later.requestFocusFromTouch();
    }

    private void failed(boolean downloading, Runnable retry) {
        if (isFinishing() || isDestroyed()) return;
        settle(getString(downloading ? R.string.update_download_failed_title : R.string.update_check_failed_title),
                getString(R.string.cloud_failed));
        offer(R.string.update_retry, retry);
    }

    private boolean automaticCheck() { return getIntent().getBooleanExtra(EXTRA_AUTOMATIC_CHECK, false); }

    private String trigger() { return automaticCheck() ? "auto" : "manual"; }

    /** Update failure kind from the exception, never its text. */
    private static String updateFailure(Exception e) {
        return ProductEvents.updateReason(e);
    }

    private void check() {
        cancelCheck();
        mandatory(TvCloud.required(this));
        showCheckingCard();
        UpdateCheck request = new UpdateCheck();
        updateCheck = request;
        request.start(() -> {
            try {
                JSONObject update = TvCloud.updateManifest(this, request);
                request.throwIfCancelled();
                long version = update.getLong("versionCode");
                int level = TvCloud.promptLevel(update);
                UpdatePackage target = new UpdatePackage(version, update.getString("sha256"));
                if (version <= BuildConfig.VERSION_CODE) {
                    deliverCheck(request, () -> {
                        if (!acceptUpdate(target, level)) return;
                        ProductEvents.send(this, "update", "step", "check", "result", "current", "trigger", trigger());
                        mandatory(false);
                        settle(getString(R.string.update_latest_title),
                                getString(R.string.update_latest_detail, BuildConfig.VERSION_NAME));
                        later.setVisibility(View.GONE);
                        offer(R.string.update_done, this::finish);
                    });
                    return;
                }
                String url = update.getString("url");
                String name = update.optString("versionName", Long.toString(version));
                String notes = TvCloud.releaseNotes(update, CompatApi.locale(getResources().getConfiguration()));
                deliverCheck(request, () -> {
                    if (!acceptUpdate(target, level)) return;
                    ProductEvents.send(this, "update", "step", "check", "result", "available", "trigger", trigger(),
                            "required", level == UpdatePolicy.FORCE ? 1 : 0, "level", UpdatePolicy.name(level));
                    if (target.isPending(this)) {
                        mandatory(level == UpdatePolicy.FORCE);
                        showReady(target);
                    } else {
                        showAvailable(version, name, level, notes, () -> download(url, target, name, true));
                    }
                });
            } catch (Exception e) {
                deliverCheck(request, () -> {
                    if (!TvCloud.mayShowUpdate(this, automaticCheck())) {
                        finish();
                        return;
                    }
                    android.util.Log.w("GenTV.Update", "Update check failed", e);
                    ProductEvents.send(this, "update", "step", "check", "result", "fail", "trigger", trigger(), "reason", updateFailure(e));
                    mandatory(TvCloud.required(this));
                    failed(false, this::check);
                });
            }
        });
    }

    private void deliverCheck(UpdateCheck request, Runnable result) {
        if (request.isCancelled()) return;
        runOnUiThread(() -> {
            // Serialize cache writes and UI callbacks with dismissal on the main thread.
            if (updateCheck != request || isFinishing() || isDestroyed()) return;
            updateCheck = null;
            if (!request.acceptResult()) {
                finish();
                return;
            }
            result.run();
        });
    }

    private boolean acceptUpdate(UpdatePackage target, int level) {
        boolean show = !automaticCheck() || TvCloud.shouldPrompt(this, target.version, level);
        // Keep the badge and clear revoked requirements even when the new policy suppresses the dialog.
        if (show || TvCloud.mayShowUpdate(this, automaticCheck())) {
            TvCloud.rememberValidated(this, target.version, level, target.hash);
        }
        if (!show) finish();
        return show;
    }

    private void showAvailable(long version, String name, int level, String notes, Runnable upgrade) {
        boolean required = level == UpdatePolicy.FORCE;
        mandatory(required);
        boolean hasNotes = !notes.isEmpty();
        boolean splitTitle = hasNotes && "zh".equals(CompatApi.locale(getResources().getConfiguration()).getLanguage());
        settle(getString(R.string.update_available_title, splitTitle ? "\n" + name : name),
                (required ? getString(R.string.cloud_required) + "\n" : "") + getString(R.string.update_available_detail));
        String current = BuildConfig.VERSION_NAME;
        boolean hasCurrent = current != null && !current.trim().isEmpty();
        versionPath.setText(hasCurrent ? current + " → " + name : name);
        String newVersion = getString(R.string.update_new_version, name);
        versionPath.setContentDescription(hasCurrent
                ? getString(R.string.cloud_current_version, current) + ", " + newVersion : newVersion);
        versionPath.setVisibility(View.VISIBLE);
        if (hasNotes) {
            SpannableString body = new SpannableString(notes);
            for (int start = 0; start < notes.length(); start++) {
                if (notes.charAt(start) == '•' && (start == 0 || notes.charAt(start - 1) == '\n')) {
                    body.setSpan(new ForegroundColorSpan(BLUE), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            releaseNotesBody.setText(body);
            setDualColumn(true);
        }
        offer(R.string.cloud_upgrade_now, upgrade);
        // Only the prompt Home opened offers silencing it, and only at the standard level.
        boolean skippable = UpdatePolicy.skippable(level) && automaticCheck();
        skip.setVisibility(skippable ? View.VISIBLE : View.GONE);
        if (skippable) {
            skip.setOnClickListener(v -> {
                TvCloud.skip(this, version);
                ProductEvents.send(this, "update", "step", "skip", "result", "ok");
                finish();
            });
        }
    }

    private void download(String url, UpdatePackage target, String name, boolean tryBackup) {
        if (!target.matchesPolicy(this)) {
            check();
            return;
        }
        long version = target.version;
        String hash = target.hash;
        working(getString(R.string.update_downloading_title, name), getString(R.string.update_downloading_detail, 0));
        ProductEvents.send(this, "update", "step", "download", "result", "start", "route", tryBackup ? "primary" : "backup");
        WORK.execute(()->{
            File file = new File(getCacheDir(),"updates/gentv.apk.part");
            try {
                file.getParentFile().mkdirs();
                // A GitHub release goes through the download proxies first; each route is downloaded and hashed on
                // its own, so a slow, broken or redirecting proxy only moves the download to the next route.
                Exception routeFailure = null;
                for (String route : TvCloud.updateRoutes(url)) {
                    try {
                        fetchUpdate(route, file, hash, name);
                        routeFailure = null;
                        break;
                    } catch (Exception failure) {
                        android.util.Log.w("GenTV.Update", "Update route failed: " + route, failure);
                        routeFailure = failure;
                        file.delete();
                    }
                }
                if (routeFailure != null) throw routeFailure;
                // fetchUpdate already verified the full checksum. Verify this same file's package before publishing it.
                UpdatePackage.verifyArchive(this, file, version);
                File ready = UpdatePackage.cachedFile(file.getParentFile(), version, hash);
                if (!file.renameTo(ready)) throw new IOException("Cannot commit update");
                if (!TvCloud.savePending(this, target)) {
                    ready.delete();
                    runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) check(); });
                    return;
                }
                ProductEvents.send(this, "update", "step", "download", "result", "ok", "route", tryBackup ? "primary" : "backup");
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    installTarget = target;
                    installing = true;
                    installHandoff.whenResumed(() -> installVerified(ready));
                });
            } catch(Exception e) {
                android.util.Log.w("GenTV.Update", "Update download failed", e); file.delete();
                ProductEvents.send(this, "update", "step", "download", "result", "fail", "route", tryBackup ? "primary" : "backup",
                        "reason", updateFailure(e));
                if (tryBackup && url.startsWith(TvCloud.BASE + "releases/")) {
                    try {
                        JSONObject backup = TvCloud.backupUpdateManifest(this);
                        if (backup.getLong("versionCode") != version || !hash.equalsIgnoreCase(backup.getString("sha256")))
                            throw new IOException("Backup does not match selected release");
                        String alternate = backup.getString("url");
                        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) download(alternate, target, name, false); });
                        return;
                    } catch (Exception backupError) { android.util.Log.w("GenTV.Update", "Backup download unavailable", backupError); }
                }
                runOnUiThread(()->failed(true, () -> download(url, target, name, true))); }
        });
    }
    /** Downloads one route into {@code file} and checks the pinned SHA-256; the caller checks the package. */
    private void fetchUpdate(String route, File file, String hash, String name) throws Exception {
        HttpURLConnection c = TvCloud.openUpdate(route);
        try (HttpResponse response = new HttpResponse(c)) {
            int status = response.status();
            if (status != 200) throw new HttpStatusException(status, "Download refused: HTTP " + status);
            String type = c.getContentType();
            if (type != null && type.startsWith("text/html")) throw new IOException("Download returned a page");
            long length=c.getContentLength();
            if(length>UpdatePackage.MAX_APK_BYTES) throw new IOException("APK too large");
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=response.takeBody(); OutputStream out=new FileOutputStream(file)) {
                byte[] buf = new byte[8192];
                long total = 0;
                int n, lastPercent = -1;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > UpdatePackage.MAX_APK_BYTES) throw new IOException("APK too large");
                    out.write(buf, 0, n);
                    digest.update(buf, 0, n);
                    if (length > 0) {
                        int percent = (int) Math.min(100, total * 100 / length);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            runOnUiThread(() -> showProgress(percent));
                        }
                    }
                }
            }
            runOnUiThread(()->{ if(!isFinishing()&&!isDestroyed()) working(getString(R.string.update_downloading_title, name), getString(R.string.update_verifying)); });
            StringBuilder actual=new StringBuilder(); for(byte b:digest.digest()) actual.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            if(!hash.equalsIgnoreCase(actual.toString())) throw new IOException("Checksum mismatch");
        } finally { c.disconnect(); }
    }
    private void showProgress(int percent) {
        if (isFinishing() || isDestroyed()) return;
        progress.setIndeterminate(false);
        progress.setProgress(percent);
        progress.setVisibility(View.VISIBLE);
        detail.setText(getString(R.string.update_downloading_detail, percent));
    }

    private void showReady(UpdatePackage target) {
        installTarget = target;
        settle(getString(R.string.update_ready_title), getString(R.string.update_ready_detail));
        offer(R.string.update_install_now, this::install);
    }

    private void install() {
        if (installing || isFinishing() || isDestroyed()) return;
        UpdatePackage target = installTarget;
        installing = true;
        working(getString(R.string.update_ready_title), getString(R.string.update_verifying));
        WORK.execute(() -> {
            try {
                File verified = target.verifiedFile(getApplicationContext());
                runOnUiThread(() -> installHandoff.whenResumed(() -> installVerified(verified)));
            } catch (Exception failure) {
                runOnUiThread(() -> installFailed(updateFailure(failure)));
            }
        });
    }

    private void installVerified(File verified) {
        if (isFinishing() || isDestroyed()) return;
        if (!installTarget.isPending(this) || !installTarget.matchesPolicy(this)) {
            installing = false;
            check();
            return;
        }
        if (ApkInstaller.askPermission(this, "update")) {
            installing = false;
            settle(getString(R.string.update_permission_title), getString(R.string.cloud_install_permission));
            offer(R.string.update_install_now, this::install);
            ProductEvents.send(this, "update", "step", "install", "result", "needs_permission");
            return;
        }
        ProductEvents.send(this, "update", "step", "install", "result", "start");
        java.util.concurrent.atomic.AtomicInteger handoffJobs = new java.util.concurrent.atomic.AtomicInteger();
        ApkInstaller.openScreen(this, verified, -1, task -> {
            handoffJobs.incrementAndGet();
            WORK.execute(() -> {
                try {
                    task.run();
                } finally {
                    // The installer posts route selection before returning. It can queue a session fallback there.
                    runOnUiThread(() -> {
                        if (handoffJobs.decrementAndGet() == 0) installHandoff.whenResumed(this::offerInstallAgain);
                    });
                }
            });
        }, () -> installFailed("installer_unavailable"));
    }

    private void offerInstallAgain() {
        if (!installing || isFinishing() || isDestroyed()) return;
        installing = false;
        settle(getString(R.string.update_ready_title), getString(R.string.cloud_install_confirm));
        offer(R.string.update_install_now, this::install);
    }

    private void installFailed(String reason) {
        if (isFinishing() || isDestroyed()) return;
        installing = false;
        ProductEvents.send(this, "update", "step", "install", "result", "fail", "reason", reason);
        TvCloud.discardPending(this, installTarget);
        failed(true, this::check);
    }
}
