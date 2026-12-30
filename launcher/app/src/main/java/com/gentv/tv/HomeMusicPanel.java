package com.gentv.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;
import org.json.JSONException;
import org.json.JSONObject;

final class HomeMusicPanel extends FrameLayout {
    interface Actions {
        void send(String action);
        void seek(int positionSeconds);
        void load(String uri, ImageView target);
    }

    static final class Labels {
        final String idleTitle, start, loading, unavailable, play, pause, previous, next, noLyrics;

        Labels(JSONObject data) throws JSONException {
            idleTitle = HomeContentModel.text(data, "idleTitle", 80, false);
            start = HomeContentModel.text(data, "start", 40, true);
            unavailable = HomeContentModel.text(data, "unavailable", 100, false);
            loading = HomeContentModel.text(data, "loading", 100, false);
            play = HomeContentModel.text(data, "play", 40, true);
            pause = HomeContentModel.text(data, "pause", 40, true);
            previous = HomeContentModel.text(data, "previous", 40, true);
            next = HomeContentModel.text(data, "next", 40, true);
            noLyrics = HomeContentModel.text(data, "noLyrics", 100, false);
        }
    }

    private static final int BLUE = 0xFF9ECFF2, QUIET = 0xFFC1CADA;
    private final Actions actions;
    private Labels labels;
    private final LinearLayout playing, transport, time;
    private final ImageView cover;
    private final TextView title, artist, elapsed, duration;
    private final ImageView previous, toggle, next;
    private final ProgressBar loading;
    private final RecyclerView lyrics;
    private final LyricsAdapter lyricAdapter = new LyricsAdapter();
    private final int lyricRowHeight, lyricTextSize;
    private final SeekBar progress;
    private String coverUri = "", currentTitle = "", activeText = "";
    private HomeMusicState displayedState;
    private ImageView lastTransport;
    private int seekPositionSeconds = -1;
    private boolean seeking;
    private boolean startInProgress;
    private long seekPendingUntil, lastSeekKeyAt;

    HomeMusicPanel(Context context, int height, Labels labels, Actions actions) {
        super(context);
        this.actions = actions;
        this.labels = labels;
        int artworkSide = Math.max(dp(55), Math.min(dp(224), Math.min((int) (height * .45f), height - dp(123))));
        setClipChildren(false);
        setPadding(dp(26), dp(8), dp(20), 0);
        playing = new LinearLayout(context);
        playing.setGravity(Gravity.CENTER_VERTICAL);
        addView(playing, new LayoutParams(-1, -1));
        LinearLayout left = new LinearLayout(context);
        left.setOrientation(LinearLayout.VERTICAL);
        playing.addView(left, new LinearLayout.LayoutParams(artworkSide, -2));
        FrameLayout coverFrame = new FrameLayout(context);
        coverFrame.setBackground(surface(0xBB33435B, dp(13), 0));
        if (android.os.Build.VERSION.SDK_INT >= 21) coverFrame.setClipToOutline(true);
        left.addView(coverFrame, new LinearLayout.LayoutParams(artworkSide, artworkSide));
        cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverFrame.addView(cover, new LayoutParams(-1, -1));
        title = label("", height >= dp(280) ? 23 : 17, Color.WHITE, true);
        artist = label("", 14, QUIET, false);
        left.addView(title);
        left.addView(artist);
        transport = new LinearLayout(context);
        transport.setGravity(Gravity.CENTER);
        transport.setClipChildren(false);
        transport.setClipToPadding(false);
        transport.setPadding(0, dp(4), 0, dp(12));
        LinearLayout.LayoutParams transportParams = new LinearLayout.LayoutParams(artworkSide, -2);
        transportParams.gravity = Gravity.CENTER_HORIZONTAL;
        left.addView(transport, transportParams);
        previous = control(R.drawable.ic_home_music_previous, labels.previous);
        toggle = control(R.drawable.ic_home_music_play, labels.play);
        next = control(R.drawable.ic_home_music_next, labels.next);
        addControl(previous, "previous");
        bindControl(toggle, "play");
        loading = new ProgressBar(context, null, android.R.attr.progressBarStyleSmall);
        loading.setIndeterminate(true);
        loading.setFocusable(false);
        loading.setClickable(false);
        loading.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        loading.setVisibility(GONE);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            loading.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        }
        FrameLayout toggleSlot = new FrameLayout(context);
        toggleSlot.setClipChildren(false);
        toggleSlot.addView(toggle, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams loadingParams = new FrameLayout.LayoutParams(
                dp(28), dp(28), Gravity.CENTER);
        toggleSlot.addView(loading, loadingParams);
        transport.addView(toggleSlot, new LinearLayout.LayoutParams(0, dp(52), 1f));
        addControl(next, "next");
        toggle.setOnClickListener(view -> {
            if (startInProgress) return;
            if (displayedState == null || "idle".equals(displayedState.status)) actions.send("start");
            else actions.send("playing".equals(displayedState.status) ? "pause" : "play");
        });
        lastTransport = toggle;
        addFocusScale(previous, 1.28f);
        addFocusScale(toggle, 1.28f);
        addFocusScale(next, 1.28f);
        toggle.setBackgroundColor(Color.TRANSPARENT);
        toggle.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        previous.setNextFocusRightId(toggle.getId());
        toggle.setNextFocusLeftId(previous.getId());
        toggle.setNextFocusRightId(next.getId());
        next.setNextFocusLeftId(toggle.getId());
        bindTransportKeys(previous, previous.getId(), toggle.getId());
        bindTransportKeys(toggle, previous.getId(), next.getId());
        bindTransportKeys(next, toggle.getId(), next.getId());
        progress = seekControl();
        progress.setId(View.generateViewId());
        previous.setNextFocusDownId(progress.getId());
        toggle.setNextFocusDownId(progress.getId());
        next.setNextFocusDownId(progress.getId());
        progress.setNextFocusUpId(lastTransport.getId());
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(artworkSide, dp(24));
        progressParams.topMargin = dp(2);
        left.addView(progress, progressParams);
        time = new LinearLayout(context);
        elapsed = label("00:00", 11, QUIET, false);
        duration = label("--:--", 11, QUIET, false);
        time.addView(elapsed, new LinearLayout.LayoutParams(0, -2, 1));
        time.addView(duration);
        time.setPadding(0, dp(5), 0, 0);
        left.addView(time, new LinearLayout.LayoutParams(artworkSide, -2));

        FrameLayout right = new FrameLayout(context);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, -1, 1);
        rightParams.leftMargin = dp(height >= dp(280) ? 69 : 44);
        playing.addView(right, rightParams);
        right.setClipChildren(true);
        lyricRowHeight = Math.min(dp(48), Math.max(dp(17), (height - dp(24)) / 5));
        lyricTextSize = height >= dp(280) ? 25 : 18;
        lyrics = new RecyclerView(context);
        lyrics.setLayoutManager(new LinearLayoutManager(context));
        lyrics.setAdapter(lyricAdapter);
        lyrics.setItemAnimator(null);
        lyrics.setFocusable(false);
        lyrics.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        lyrics.setOverScrollMode(OVER_SCROLL_NEVER);
        lyrics.setClipToPadding(false);
        FrameLayout.LayoutParams lyricParams = new FrameLayout.LayoutParams(-1, lyricRowHeight * 5, Gravity.TOP);
        lyricParams.topMargin = dp(height >= dp(280) ? 68 : 46);
        right.addView(lyrics, lyricParams);
    }

    void setLabels(Labels labels, String itemId) {
        this.labels = labels;
        previous.setContentDescription(labels.previous);
        next.setContentDescription(labels.next);
        toggle.setTag(itemId);
    }

    void render(HomeMusicState state, boolean starting, boolean unavailable) {
        displayedState = state;
        startInProgress = starting;
        boolean isPlaying = state != null && "playing".equals(state.status);
        setControl(previous, state != null && state.previous);
        setControl(next, state != null && state.next);
        loading.setVisibility(starting ? VISIBLE : GONE);
        if (starting) {
            toggle.setImageDrawable(null);
            toggle.setColorFilter(Color.TRANSPARENT);
            toggle.setContentDescription(labels.loading);
        } else {
            toggle.setImageResource(isPlaying ? R.drawable.ic_home_music_pause : R.drawable.ic_home_music_play);
            toggle.setColorFilter(toggle.isFocused() ? BLUE : Color.WHITE, PorterDuff.Mode.SRC_IN);
            toggle.setContentDescription(isPlaying ? labels.pause : labels.play);
        }
        title.setText(state == null ? labels.idleTitle : state.title);
        artist.setText(state == null ? "" : state.artist);
        int total = state == null ? 0 : state.duration;
        if (seekPositionSeconds >= 0 && !seeking
                && (SystemClock.elapsedRealtime() >= seekPendingUntil
                || state != null && Math.abs(state.position - seekPositionSeconds) <= 3)) {
            seekPositionSeconds = -1;
        }
        int position = seekPositionSeconds >= 0 ? seekPositionSeconds : state == null ? 0 : state.position;
        elapsed.setText(formatTime(position));
        duration.setText(total == 0 ? "--:--" : formatTime(total));
        boolean hasProgress = state != null && total > 0;
        boolean canSeek = hasProgress && state.seekable;
        int progressVisibility = state == null ? INVISIBLE : VISIBLE;
        progress.setVisibility(progressVisibility);
        time.setVisibility(progressVisibility);
        progress.setEnabled(true);
        progress.setFocusable(true);
        progress.setFocusableInTouchMode(true);
        progress.setAlpha(canSeek ? 1f : hasProgress ? .72f : .42f);
        progress.setProgress(total == 0 ? 0 : Math.round(Math.min(1f, position / (float) total) * progress.getMax()));
        String image = state == null ? "" : state.image;
        if (!image.isEmpty() && !image.equals(coverUri)) {
            coverUri = image;
            actions.load(coverUri, cover);
        } else if (image.isEmpty()) {
            coverUri = "";
            if (state == null || !state.imagePending) cover.setImageDrawable(null);
        }
        if (state != null) {
            updateLyrics(state);
        } else {
            String notice = starting ? labels.loading : unavailable ? labels.unavailable : "";
            lyricAdapter.set(new String[]{"", "", notice, "", ""}, -1);
            currentTitle = "";
            activeText = "";
        }
    }

    private void updateLyrics(HomeMusicState state) {
        boolean empty = true;
        for (String line : state.lines) empty &= line.isEmpty();
        String current = state.activeLine >= 0 ? state.lines[state.activeLine] : "";
        String[] values = state.lines.clone();
        if (empty) {
            if ("loading".equals(state.status)) values[2] = labels.loading;
            else if (!"idle".equals(state.status)) values[2] = labels.noLyrics;
        }
        lyricAdapter.set(values, state.activeLine);
        if (currentTitle.equals(state.title) && !current.isEmpty() && !activeText.isEmpty() && !current.equals(activeText)) {
            lyrics.animate().cancel();
            lyrics.setTranslationY(0);
        }
        currentTitle = state.title;
        activeText = current;
    }

    View target() { return displayedState == null ? toggle : progress; }

    boolean isTransportFocus(View view) {
        return view == previous || view == toggle || view == next;
    }

    boolean expectsCover(ImageView target, String uri) {
        return cover == target && coverUri.equals(uri);
    }

    void forgetCover() { coverUri = ""; }

    private void addControl(ImageView button, String action) {
        bindControl(button, action);
        transport.addView(button, new LinearLayout.LayoutParams(0, dp(52), 1f));
    }

    private void bindControl(ImageView button, String action) {
        button.setTag(action);
        button.setOnClickListener(view -> actions.send((String) view.getTag()));
    }

    private void bindTransportKeys(View button, int leftId, int rightId) {
        button.setOnKeyListener((view, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                progress.requestFocus();
                return true;
            }
            int target = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? leftId
                    : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? rightId : 0;
            if (target == 0) return false;
            View next = findViewById(target);
            if (next != null) next.requestFocus();
            return true;
        });
    }

    private SeekBar seekControl() {
        SeekBar bar = new SeekBar(getContext());
        bar.setMax(1000);
        bar.setBackgroundColor(Color.TRANSPARENT);
        bar.setProgressDrawable(new MusicProgressDrawable(dp(1)));
        bar.setThumb(new MusicProgressThumb(dp(18)));
        bar.setPadding(dp(9), 0, dp(9), 0);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            bar.setSplitTrack(false);
            bar.setProgressTintList(null);
            bar.setProgressBackgroundTintList(null);
            bar.setThumbTintList(null);
        }
        bar.setContentDescription("播放进度，左右键快退或快进十秒");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar control, int value, boolean fromUser) {
                if (fromUser) previewSeek(value);
            }

            @Override public void onStartTrackingTouch(SeekBar control) {
                seeking = true;
            }

            @Override public void onStopTrackingTouch(SeekBar control) {
                commitSeek();
            }
        });
        bar.setOnKeyListener((control, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && event.getAction() == KeyEvent.ACTION_DOWN) {
                lastTransport.requestFocus();
                return true;
            }
            if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                HomeMusicState state = displayedState;
                if (state == null || !state.seekable || state.duration <= 0) return true;
                if (event.getRepeatCount() == 0) {
                    seeking = true;
                    seekPositionSeconds = state.position;
                    lastSeekKeyAt = 0;
                }
                if (event.getRepeatCount() == 0 || event.getEventTime() - lastSeekKeyAt >= 120) {
                    lastSeekKeyAt = event.getEventTime();
                    int base = seekPositionSeconds >= 0 ? seekPositionSeconds : state.position;
                    previewSeconds(base + (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 10 : -10), state.duration);
                }
            } else if (event.getAction() == KeyEvent.ACTION_UP && seeking) {
                commitSeek();
            }
            return true;
        });
        bar.setOnFocusChangeListener((view, focused) -> {
            SeekBar control = (SeekBar) view;
            if (focused) {
                control.setNextFocusUpId(lastTransport.getId());
                if (control.getProgressDrawable() != null) {
                    control.getProgressDrawable().setState(control.getDrawableState());
                }
                if (control.getThumb() != null) {
                    control.getThumb().setState(control.getDrawableState());
                }
                control.invalidate();
            }
            if (!focused && seeking) commitSeek();
        });
        return bar;
    }

    private void previewSeek(int value) {
        HomeMusicState state = displayedState;
        if (state == null || state.duration <= 0) return;
        seeking = true;
        previewSeconds(Math.round(state.duration * value / (float) progress.getMax()), state.duration);
    }

    private void previewSeconds(int seconds, int duration) {
        seekPositionSeconds = Math.max(0, Math.min(duration - 1, seconds));
        elapsed.setText(formatTime(seekPositionSeconds));
        progress.setProgress(Math.round(seekPositionSeconds * progress.getMax() / (float) duration));
    }

    private void commitSeek() {
        if (!seeking) return;
        seeking = false;
        if (seekPositionSeconds < 0) return;
        seekPendingUntil = SystemClock.elapsedRealtime() + 5_000;
        actions.seek(seekPositionSeconds);
    }

    private void setControl(View button, boolean enabled) {
        if (button.isFocused() && !enabled) toggle.requestFocus();
        button.setEnabled(enabled);
        button.setFocusable(enabled);
        button.setAlpha(enabled ? 1f : .46f);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(null, bold ? Typeface.BOLD : Typeface.NORMAL);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private ImageView control(int icon, String description) {
        ImageView view = new ImageView(getContext());
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setImageResource(icon);
        view.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        view.setContentDescription(description);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setId(View.generateViewId());
        view.setBackgroundColor(Color.TRANSPARENT);
        return view;
    }

    private void addFocusScale(ImageView view, float scale) {
        view.setOnFocusChangeListener((target, focused) -> {
            if (focused) {
                lastTransport = view;
                progress.setNextFocusUpId(view.getId());
            }
            ((ImageView) target).setColorFilter(focused ? BLUE : Color.WHITE, PorterDuff.Mode.SRC_IN);
            animateScale(target, focused ? scale : 1f);
        });
    }

    private void animateScale(View view, float scale) {
        view.animate().cancel();
        MotionPreferences motion = MotionPreferences.get(view.getContext());
        if (motion.animateHome() && motion.systemAnimations()) {
            view.animate().scaleX(scale).scaleY(scale).setDuration(120).start();
        } else {
            view.setScaleX(scale);
            view.setScaleY(scale);
        }
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private static final class MusicProgressDrawable extends Drawable {
        private final int trackHeight;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private boolean focused;

        MusicProgressDrawable(int trackHeight) {
            this.trackHeight = trackHeight;
        }

        @Override public boolean isStateful() {
            return true;
        }

        @Override public boolean onStateChange(int[] state) {
            boolean next = false;
            for (int value : state) {
                if (value == android.R.attr.state_focused) {
                    next = true;
                    break;
                }
            }
            if (focused == next) return false;
            focused = next;
            invalidateSelf();
            return true;
        }

        @Override public boolean onLevelChange(int level) {
            invalidateSelf();
            return true;
        }

        @Override public void draw(Canvas canvas) {
            float top = getBounds().exactCenterY() - trackHeight / 2f;
            float bottom = top + trackHeight;
            float radius = trackHeight / 2f;
            paint.setColor(0xAAB4BEC9);
            track.set(getBounds().left, top, getBounds().right, bottom);
            canvas.drawRoundRect(track, radius, radius, paint);
            float filled = getBounds().left + getBounds().width() * (getLevel() / 10_000f);
            paint.setColor(focused ? BLUE : Color.WHITE);
            track.right = filled;
            canvas.drawRoundRect(track, radius, radius, paint);
        }

        @Override public int getIntrinsicWidth() {
            return -1;
        }

        @Override public int getIntrinsicHeight() {
            return trackHeight;
        }

        @Override public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static final class MusicProgressThumb extends Drawable {
        private final int size;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean focused;

        MusicProgressThumb(int size) {
            this.size = size;
        }

        @Override public boolean isStateful() {
            return true;
        }

        @Override public boolean onStateChange(int[] state) {
            boolean next = false;
            for (int value : state) {
                if (value == android.R.attr.state_focused) {
                    next = true;
                    break;
                }
            }
            if (focused == next) return false;
            focused = next;
            invalidateSelf();
            return true;
        }

        @Override public void draw(Canvas canvas) {
            paint.setColor(focused ? BLUE : Color.WHITE);
            float radius = Math.min(getBounds().width(), getBounds().height()) * (focused ? .42f : .20f);
            canvas.drawCircle(getBounds().exactCenterX(), getBounds().exactCenterY(), radius, paint);
        }

        @Override public int getIntrinsicWidth() {
            return size;
        }

        @Override public int getIntrinsicHeight() {
            return size;
        }

        @Override public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private final class LyricsAdapter extends RecyclerView.Adapter<LineHolder> {
        private String[] values = {"", "", "", "", ""};
        private int active = -1;

        @Override public int getItemCount() { return values.length; }

        @Override public LineHolder onCreateViewHolder(android.view.ViewGroup parent, int viewType) {
            TextView line = label("", lyricTextSize, QUIET, false);
            line.setLayoutParams(new RecyclerView.LayoutParams(-1, lyricRowHeight));
            return new LineHolder(line);
        }

        @Override public void onBindViewHolder(LineHolder holder, int position) {
            holder.text.setText(values[position]);
            boolean selected = position == active;
            holder.text.setTextColor(selected ? BLUE : QUIET);
            holder.text.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            holder.text.setAlpha(selected ? 1f : .72f);
        }

        void set(String[] incoming, int selected) {
            values = incoming.clone();
            active = selected;
            notifyItemRangeChanged(0, values.length);
            if (selected < 0) return;
            LinearSmoothScroller scroller = new LinearSmoothScroller(getContext()) {
                @Override public int calculateDtToFit(int viewStart, int viewEnd, int boxStart,
                                                       int boxEnd, int snapPreference) {
                    return (lyrics.getHeight() - viewStart - viewEnd) / 2;
                }
            };
            scroller.setTargetPosition(selected);
            LinearLayoutManager manager = (LinearLayoutManager) lyrics.getLayoutManager();
            if (manager != null) manager.startSmoothScroll(scroller);
        }
    }

    private static final class LineHolder extends RecyclerView.ViewHolder {
        final TextView text;
        LineHolder(TextView text) {
            super(text);
            this.text = text;
        }
    }

    private GradientDrawable surface(int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        if (stroke != 0) drawable.setStroke(dp(2), stroke);
        return drawable;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static String formatTime(int seconds) {
        return String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }
}
