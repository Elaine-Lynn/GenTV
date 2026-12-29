package com.gentv.tv;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * The screensaver tab: one picture per choice along the bottom, a large preview of the one in focus above them, and
 * beside it that screensaver's name and settings. Moving along the pictures only previews; OK sets that screensaver.
 * Everything is laid out in fractions of the screen so it fits one page on every TV.
 */
final class ScreensaverPage extends FrameLayout {
    interface Host {
        /** Moves focus back to the page tabs. */
        void focusTabs();
        /** Lights the page with the colours of the shown picture; null for none. */
        void light(AmbientBackdropView.Scene scene);
        /** Runs on the page's main thread while the page is open. */
        void post(Runnable action);
    }

    private static final String KEY_LAST_MINUTES = "screensaver_last_minutes";
    private static final int[] MINUTES = {2, 10, 60};
    private static final int INK_DARK = 0xFF121418, INK_LIGHT = 0xFFF5F7FA, INK_SOFT = 0xC2DCE6F2;
    private static final int FOCUS_WHITE = 0xF7FFFFFF, HAIRLINE = 0x24FFFFFF;
    private static final int SIDE = 50, PANEL_WIDTH = 296, PANEL_TOP = 195, ROW_HEIGHT = 46, OPTION_HEIGHT = 36;
    private static final int PICTURE_WIDTH = 960, PICTURE_HEIGHT = 540;
    private static final long SETTLE_MS = 90;

    private static final class Picture {
        final Bitmap bitmap;
        final AmbientBackdropView.Scene scene;
        Picture(Bitmap bitmap, AmbientBackdropView.Scene scene) { this.bitmap = bitmap; this.scene = scene; }
    }

    private final Activity activity;
    private final Host host;
    private final Executor worker;
    private final Typeface regular, medium;
    private final boolean animate, chinese, constrained;
    /** One layout unit, see {@link #unit}. */
    private final float unit;
    private final FrameLayout page;
    private final ScreensaverPictureView stage;
    private final TextView family, name, state, okHint;
    private final LinearLayout words;
    private final List<Card> cards = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private final Row timeRow, brightnessRow, fullRow;
    /** The open list of values, and the row it belongs to. */
    private LinearLayout menu;
    private Row menuRow;
    /** Decoded previews: each is two megabytes, so only the neighbours of the one in focus stay. */
    private final LruCache<ScreensaverLook, Picture> pictures = new LruCache<>(3);
    private ScreensaverLook shown;
    private boolean visible, closed;
    private final Runnable loadShown = this::loadShown;
    private final Runnable minuteTick = new Runnable() {
        @Override public void run() {
            stage.invalidate();
            for (Card card : cards) card.picture.invalidate();
            postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000);
        }
    };

    /** One layout unit in pixels: a 540th of the screen's height, or a 960th of its width where that is less. */
    static float unit(Context context) {
        android.util.DisplayMetrics screen = context.getResources().getDisplayMetrics();
        return Math.min(screen.widthPixels / 960f, screen.heightPixels / 540f);
    }

    ScreensaverPage(Activity activity, Host host, Executor worker, Typeface regular, Typeface medium, boolean animate) {
        super(activity);
        this.activity = activity;
        this.host = host;
        this.worker = worker;
        this.regular = regular;
        this.medium = medium;
        this.animate = animate;
        chinese = "zh".equals(CompatApi.locale(getResources().getConfiguration()).getLanguage());
        constrained = CompatApi.constrainedHeap(CompatApi.service(activity, ActivityManager.class));
        unit = unit(activity);
        setClipChildren(false);
        setClipToPadding(false);

        page = new FrameLayout(activity);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        addView(page, new LayoutParams(u(960), u(540), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        words = vertical();
        family = label(14.5f, INK_SOFT, regular);
        words.addView(family);
        LinearLayout title = horizontal();
        name = label(chinese ? 37 : 32, 0xFFFFFFFF, medium);
        bold(name, true);
        title.addView(name);
        state = label(13, INK_SOFT, regular);
        LinearLayout.LayoutParams beside = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        beside.setMarginStart(u(15));
        title.addView(state, beside);   // the row aligns both on their baseline
        words.addView(title, below(10));
        page.addView(words, at(Gravity.START | Gravity.TOP, 330, 90, SIDE, 98));

        LinearLayout panel = vertical();
        panel.setBackground(shape(0x1AFFFFFF, 0x1FFFFFFF, .8f, 14));
        timeRow = addRow(panel, R.drawable.ic_saver_time, copy("启动等待时间", "Start after"));
        brightnessRow = addRow(panel, R.drawable.ic_qs_display, copy("时钟亮度", "Clock brightness"));
        fullRow = addRow(panel, R.drawable.ic_saver_fullscreen, copy("全屏预览", "Full-screen preview"));
        page.addView(panel, at(Gravity.START | Gravity.TOP, PANEL_WIDTH, ROW_HEIGHT * 3, SIDE, PANEL_TOP));

        FrameLayout frame = new FrameLayout(activity);
        stage = new ScreensaverPictureView(activity, copy("群山与云海", "Mountains above the clouds"));
        CompatApi.roundClip(stage, u(18));
        frame.addView(stage, new LayoutParams(-1, -1));
        View edge = new View(activity);
        edge.setBackground(shape(0, 0x47FFFFFF, .9f, 18));
        frame.addView(edge, new LayoutParams(-1, -1));
        page.addView(frame, at(Gravity.END | Gravity.TOP, 526, 296, SIDE, 37));

        LinearLayout heading = horizontal();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView styles = label(18, 0xFFFFFFFF, medium);
        bold(styles, true);
        styles.setText(copy("屏保样式", "Screensavers"));
        heading.addView(styles);
        heading.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
        heading.addView(arrowsKey());
        heading.addView(hint(copy("切换", "Browse")), beside(7));
        TextView ok = label(10.5f, INK_LIGHT, medium);
        ok.setTypeface(medium, Typeface.BOLD);
        ok.setText("OK");
        ok.setGravity(Gravity.CENTER);
        ok.setBackground(keycap());
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(u(23), u(16));
        okLp.setMarginStart(u(15));
        heading.addView(ok, okLp);
        okHint = hint("");
        heading.addView(okHint, beside(7));
        page.addView(heading, at(Gravity.START | Gravity.TOP, 860, 24, SIDE, 365));

        page.addView(buildCards(), at(Gravity.START | Gravity.TOP, 960, 110, 0, 405));

        shown = active();
        showWords(shown);
        refresh();
    }

    // ---- Opening and closing ----------------------------------------------------------------------------------

    /** The tab came into or went out of view. */
    void setActive(boolean active) {
        if (visible == active || closed) return;
        visible = active;
        removeCallbacks(minuteTick);
        stage.setDrifting(active && animate && !constrained);
        if (!active) { closeMenu(false); removeCallbacks(loadShown); return; }
        minuteTick.run();
        shown = null;   // the picture and its light are shown again on every visit
        preview(active());
        loadCards();
        rise();
    }

    void close() {
        closed = true;
        visible = false;
        removeCallbacks(minuteTick);
        removeCallbacks(loadShown);
        stage.release();
        for (Card card : cards) card.picture.release();
        pictures.evictAll();
    }

    boolean focusCards() { return cards.get((shown != null ? shown : active()).ordinal()).requestFocus(); }

    /** From the tabs: OK goes straight to the pictures, Down to what lies below, which is the first setting. */
    boolean enter(boolean below) {
        if (below) for (Row row : rows) if (row.isEnabled()) return row.requestFocus();
        return focusCards();
    }

    /** The pictures rise in one after another as the tab opens. */
    private void rise() {
        if (!animate) return;
        for (int i = 0; i < cards.size(); i++) {
            View card = cards.get(i);
            card.setAlpha(0f);
            card.setTranslationY(u(18));
            card.animate().alpha(1f).translationY(0f).setStartDelay(60 + 38L * i).setDuration(520)
                    .setInterpolator(CompatApi.easeOut()).start();
        }
    }

    // ---- The pictures -----------------------------------------------------------------------------------------

    private View buildCards() {
        LinearLayout strip = horizontal();
        strip.setPadding(u(SIDE), 0, u(SIDE), 0);
        ScreensaverLook[] looks = ScreensaverLook.values();
        // The row ends exactly on both page margins.
        int gap = 12;
        float width = (960f - SIDE * 2 - gap * (looks.length - 1)) / looks.length;
        for (int i = 0; i < looks.length; i++) {
            Card card = new Card(getContext(), looks[i], u(width), u(width * 9 / 16));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(u(width), ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) params.setMarginStart(u(gap));
            strip.addView(card, params);
            cards.add(card);
        }
        return strip;
    }

    private final class Card extends LinearLayout {
        final ScreensaverLook look;
        final ScreensaverPictureView picture;
        private final View ring, check;
        private final TextView caption;

        Card(Context context, ScreensaverLook look, int width, int height) {
            super(context);
            this.look = look;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setClipChildren(false);
            setClipToPadding(false);
            setFocusable(true);
            setClickable(true);
            CompatApi.disableDefaultFocusHighlight(this);

            FrameLayout cover = new FrameLayout(context);
            cover.setClipChildren(false);
            picture = new ScreensaverPictureView(context, null);
            picture.show(look, null, false);
            CompatApi.roundClip(picture, u(10));
            cover.addView(picture, new FrameLayout.LayoutParams(-1, -1));
            check = new WallpaperCardMarks.InUse(context);
            FrameLayout.LayoutParams mark = new FrameLayout.LayoutParams(u(19), u(19), Gravity.TOP | Gravity.END);
            mark.setMargins(u(4), u(4), u(4), 0);
            cover.addView(check, mark);
            View edge = new View(context);
            edge.setBackground(shape(0, HAIRLINE, .8f, 10));
            cover.addView(edge, new FrameLayout.LayoutParams(-1, -1));
            // The focus ring stands clear of the picture, so it reads on white and black ones alike.
            int clear = u(5);
            ring = new View(context);
            ring.setBackground(shape(0, FOCUS_WHITE, 2.2f, 15));
            FrameLayout.LayoutParams around = new FrameLayout.LayoutParams(width + clear * 2, height + clear * 2);
            around.setMargins(-clear, -clear, -clear, -clear);
            cover.addView(ring, around);
            addView(cover, new LayoutParams(width, height));

            caption = label(13.5f, INK_SOFT, regular);
            caption.setText(title(look));
            caption.setGravity(Gravity.CENTER);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            LayoutParams below = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            below.topMargin = u(14);
            addView(caption, below);

            setOnFocusChangeListener((v, focused) -> {
                style(look == active());
                scale(focused ? 1.03f : 1f);
                if (focused) preview(look);
            });
            setOnClickListener(v -> choose(look));
        }

        void style(boolean active) {
            boolean focused = isFocused();
            ring.setVisibility(focused ? VISIBLE : INVISIBLE);
            check.setVisibility(active ? VISIBLE : INVISIBLE);
            caption.setTextColor(focused ? 0xFFFFFFFF : INK_SOFT);
            bold(caption, focused);
            setContentDescription((look.clock != null ? family(look) + " " : "") + title(look)
                    + (active ? copy("，正在使用", ", in use") : ""));
        }

        private void scale(float target) {
            if (!animate) { setScaleX(target); setScaleY(target); return; }
            // Not through animate(): that one belongs to the arrival, and would be cut short half way up.
            android.animation.ObjectAnimator grow = android.animation.ObjectAnimator.ofPropertyValuesHolder(this,
                    android.animation.PropertyValuesHolder.ofFloat(SCALE_X, target),
                    android.animation.PropertyValuesHolder.ofFloat(SCALE_Y, target));
            Object running = getTag(R.id.panel);
            if (running instanceof android.animation.Animator) ((android.animation.Animator) running).cancel();
            setTag(R.id.panel, grow);
            grow.setDuration(240);
            grow.setInterpolator(CompatApi.easeOut());
            grow.start();
        }
    }

    /** Shows a screensaver in the large preview without setting it. */
    private void preview(ScreensaverLook look) {
        showWords(look);
        if (look == shown) return;
        shown = look;
        refreshRows();
        removeCallbacks(loadShown);
        // A quick run along the pictures decodes only the one it stops on.
        if (pictures.get(look) != null || look == ScreensaverLook.OFF) loadShown();
        else postDelayed(loadShown, SETTLE_MS);
    }

    private void loadShown() {
        ScreensaverLook look = shown;
        if (look == null || closed) return;
        Picture ready = pictures.get(look);
        if (ready != null || look == ScreensaverLook.OFF) { show(look, ready); return; }
        Context app = getContext().getApplicationContext();
        worker.execute(() -> {
            Bitmap bitmap = decode(app, look, 1);
            Picture picture = bitmap == null ? null : new Picture(bitmap, AmbientBackdropView.sceneFrom(bitmap));
            host.post(() -> {
                if (closed) return;
                if (picture != null) pictures.put(look, picture);
                if (look == shown) show(look, picture);
            });
        });
    }

    private void show(ScreensaverLook look, Picture picture) {
        stage.show(look, picture == null ? null : picture.bitmap, animate);
        if (visible) host.light(picture == null ? null : picture.scene);
    }

    private void loadCards() {
        Context app = getContext().getApplicationContext();
        for (Card card : cards) {
            if (card.look == ScreensaverLook.OFF || card.picture.getTag() != null) continue;
            card.picture.setTag(Boolean.TRUE);
            worker.execute(() -> {
                Bitmap bitmap = decode(app, card.look, 4);
                host.post(() -> { if (!closed) card.picture.show(card.look, bitmap, false); });
            });
        }
    }

    /** Worker thread. Null leaves the dark surface in place. */
    private Bitmap decode(Context app, ScreensaverLook look, int sample) {
        try {
            if (look == ScreensaverLook.WALLPAPER)
                return WallpaperThumbnail.picture(app, PICTURE_WIDTH / sample, PICTURE_HEIGHT / sample);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            options.inSampleSize = sample;
            options.inPreferredConfig = constrained ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeResource(app.getResources(), look.picture, options);
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            android.util.Log.w("GenTV.Wallpaper", "Cannot load screensaver picture", unavailable);
            return null;
        }
    }

    // ---- Words ------------------------------------------------------------------------------------------------

    private void showWords(ScreensaverLook look) {
        boolean changed = !title(look).contentEquals(name.getText()), inUse = look == active(), off = look == ScreensaverLook.OFF;
        family.setText(family(look));
        name.setText(title(look));
        state.setText(off ? inUse ? copy("屏保已关闭", "Screensaver is off") : ""
                : inUse ? copy("使用中", "In use") : copy("预览中", "Preview"));
        okHint.setText(off ? copy("关闭屏保", "Turn off") : copy("设为屏保", "Set"));
        if (!changed || !animate || !visible) return;
        words.animate().cancel();
        words.setAlpha(.25f);
        words.setTranslationY(u(6));
        words.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(CompatApi.easeOut()).start();
    }

    private String family(ScreensaverLook look) {
        if (look.clock != null) return copy("翻页时钟", "Flip clock");
        switch (look) {
            case AERIAL: return copy("实景视频", "Video");
            case WALLPAPER: return copy("壁纸", "Wallpaper");
            default: return copy("屏保", "Screensaver");
        }
    }

    private String title(ScreensaverLook look) {
        switch (look) {
            case AERIAL: return copy("航拍视频", "Aerial");
            case GRAPHITE: return copy("石墨", "Graphite");
            case GLACIER: return copy("冰川", "Glacier");
            case PORCELAIN: return copy("白瓷", "Porcelain");
            case MORNING: return copy("晨光家居", "Morning home");
            case WALLPAPER: return copy("当前壁纸", "Wallpaper");
            default: return copy("关闭", "Off");
        }
    }

    // ---- Settings ---------------------------------------------------------------------------------------------

    /** One line of the settings panel. Its value is chosen from a list that opens beside it. */
    private final class Row extends LinearLayout {
        final String title;
        final ImageView icon, chevron;
        final TextView label, value;
        final View line;

        Row(Context context, int image, String title, boolean first) {
            super(context);
            this.title = title;
            setOrientation(VERTICAL);
            setFocusable(true);
            setClickable(true);
            CompatApi.disableDefaultFocusHighlight(this);
            line = new View(context);
            line.setBackgroundColor(first ? 0 : 0x1FFFFFFF);
            LayoutParams lineLp = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, u(.7f)));
            lineLp.setMarginStart(u(44));
            lineLp.setMarginEnd(u(15));
            addView(line, lineLp);
            LinearLayout content = horizontal();
            content.setGravity(Gravity.CENTER_VERTICAL);
            content.setPadding(u(15), 0, u(13), 0);
            icon = new ImageView(context);
            icon.setImageResource(image);
            content.addView(icon, new LayoutParams(u(18), u(18)));
            label = label(14.5f, INK_LIGHT, medium);
            label.setText(title);
            LayoutParams labelLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            labelLp.setMarginStart(u(11));
            content.addView(label, labelLp);
            value = label(14, INK_SOFT, regular);
            content.addView(value);
            chevron = new ImageView(context);
            chevron.setImageResource(R.drawable.ic_qs_chevron);
            LayoutParams chevronLp = new LayoutParams(u(15), u(15));
            chevronLp.setMarginStart(u(9));
            content.addView(chevron, chevronLp);
            addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
            setOnFocusChangeListener((v, focused) -> style());
            setOnClickListener(v -> { if (this == fullRow) playShown(); else openMenu(this); });
        }

        /** An unavailable row stays in place, faded, with the reason instead of its value. */
        void set(String text, boolean available) {
            value.setText(text);
            setEnabled(available);
            setFocusable(available);
            setContentDescription(text.isEmpty() ? title : title + copy("，", ", ") + text);
            style();
        }

        void style() {
            boolean lit = isFocused(), on = isEnabled();
            // While its list is open the row stays marked as the place the list belongs to.
            setBackground(lit ? shape(FOCUS_WHITE, 0, 0, 13) : menuRow == this ? shape(0x24FFFFFF, 0, 0, 13) : null);
            int ink = lit ? INK_DARK : INK_LIGHT, soft = lit ? 0xB3121418 : INK_SOFT;
            icon.setColorFilter(ink);
            label.setTextColor(ink);
            value.setTextColor(soft);
            chevron.setColorFilter(soft);
            chevron.setVisibility(on ? VISIBLE : GONE);
            float alpha = on ? 1f : .42f;
            icon.setAlpha(alpha);
            label.setAlpha(alpha);
            value.setAlpha(on ? 1f : .6f);
        }
    }

    private Row addRow(LinearLayout panel, int icon, String title) {
        Row row = new Row(getContext(), icon, title, rows.isEmpty());
        panel.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rows.add(row);
        return row;
    }

    private void refreshRows() {
        boolean on = shown != ScreensaverLook.OFF, clock = shown != null && shown.clock != null;
        timeRow.set(on ? minutesName(chosenMinutes()) : "", on);
        brightnessRow.set(clock ? brightnessNames()[brightness()] : copy("仅翻页时钟", "Flip clocks only"), clock);
        fullRow.set("", on);
    }

    private String minutesName(int minutes) { return copy(minutes + " 分钟", minutes + " min"); }

    private String[] brightnessNames() {
        return chinese ? new String[]{"最亮", "较亮", "较暗", "最暗"}
                : new String[]{"Brightest", "Bright", "Dim", "Dimmest"};
    }

    /** The list opens over the edge of the preview, beside its row. The preview follows the brightness in focus. */
    private void openMenu(Row row) {
        closeMenu(false);
        boolean time = row == timeRow;
        String[] names = brightnessNames();
        int selected = brightness();
        if (time) {
            names = new String[MINUTES.length];
            for (int i = 0; i < names.length; i++) {
                names[i] = minutesName(MINUTES[i]);
                if (MINUTES[i] == chosenMinutes()) selected = i;
            }
        }
        menuRow = row;
        menu = vertical();
        menu.setPadding(u(5), u(5), u(5), u(5));
        menu.setBackground(shape(0xF51B2236, 0x33FFFFFF, .8f, 14));
        CompatApi.elevation(menu, u(14));
        for (int i = 0; i < names.length; i++) menu.addView(option(names[i], i, i == selected, time),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, u(OPTION_HEIGHT)));
        LayoutParams place = at(Gravity.START | Gravity.TOP, 142, names.length * OPTION_HEIGHT + 10,
                SIDE + PANEL_WIDTH + 8, PANEL_TOP + ROW_HEIGHT * rows.indexOf(row));
        page.addView(menu, place);
        menu.getChildAt(selected).requestFocus();
        row.style();
        if (!animate) return;
        menu.setAlpha(0f);
        menu.setTranslationX(u(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 8 : -8));
        menu.animate().alpha(1f).translationX(0f).setDuration(200).setInterpolator(CompatApi.easeOut()).start();
    }

    private View option(String text, int index, boolean selected, boolean time) {
        LinearLayout option = horizontal();
        option.setGravity(Gravity.CENTER_VERTICAL);
        option.setPadding(u(13), 0, u(11), 0);
        option.setFocusable(true);
        option.setClickable(true);
        option.setSelected(selected);
        option.setContentDescription(text);
        CompatApi.disableDefaultFocusHighlight(option);
        TextView label = label(14, INK_LIGHT, selected ? medium : regular);
        label.setText(text);
        option.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tick = label(13, INK_LIGHT, medium);
        tick.setText("✓");
        tick.setVisibility(selected ? VISIBLE : INVISIBLE);
        option.addView(tick);
        option.setOnFocusChangeListener((v, focused) -> {
            option.setBackground(focused ? shape(FOCUS_WHITE, 0, 0, 10) : null);
            option.setPadding(u(13), 0, u(11), 0);
            label.setTextColor(focused ? INK_DARK : INK_LIGHT);
            tick.setTextColor(focused ? INK_DARK : INK_LIGHT);
            if (focused && !time) stage.setDim(FlipClockStyle.dim(index));
        });
        option.setOnClickListener(v -> {
            if (time) setMinutes(MINUTES[index]); else setBrightness(index);
            closeMenu(true);
        });
        return option;
    }

    /** @param focusRow whether the focus goes back to the row the list was opened from */
    private void closeMenu(boolean focusRow) {
        if (menu == null) return;
        View closing = menu;
        Row row = menuRow;
        menu = null;
        menuRow = null;
        if (focusRow) row.requestFocus();
        closing.animate().cancel();
        page.removeView(closing);
        refresh();
    }

    /** Plays the previewed screensaver full screen, as it will look, without setting it. Any key returns here. */
    private void playShown() {
        Class<?> screen = shown.clock != null ? FlipClockActivity.class
                : shown == ScreensaverLook.AERIAL ? AerialScreensaverActivity.class : WallpaperScreensaverActivity.class;
        Intent intent = new Intent(activity, screen);
        if (shown.clock != null) intent.putExtra(FlipClockActivity.EXTRA_STYLE, shown.clock.key);
        if (shown == ScreensaverLook.AERIAL) {
            // The still holds the screen until the first video has loaded.
            Picture still = pictures.get(shown);
            AerialScreensaverActivity.setEntryFrame(still == null ? null : still.bitmap);
        }
        ProductEvents.send(getContext(), "screensaver_start", "trigger", "preview", "style", shown.style);
        activity.startActivity(intent);
        ScreensaverActivity.enterTransition(activity);
    }

    private SharedPreferences settings() {
        return getContext().getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
    }

    private int minutes() {
        return ScreensaverIdle.minutes(settings().getInt(ScreensaverIdle.MINUTES_KEY, ScreensaverIdle.DEFAULT_MINUTES));
    }

    /** The start time in use, or the one that comes back when a screensaver is chosen again. */
    private int chosenMinutes() {
        int minutes = minutes();
        if (minutes == 0) minutes = ScreensaverIdle.minutes(settings().getInt(KEY_LAST_MINUTES, ScreensaverIdle.DEFAULT_MINUTES));
        return minutes == 0 ? ScreensaverIdle.DEFAULT_MINUTES : minutes;
    }

    private int brightness() { return FlipClockStyle.brightness(settings().getInt(FlipClockStyle.BRIGHTNESS_KEY, 0)); }

    private ScreensaverLook active() {
        SharedPreferences settings = settings();
        return ScreensaverLook.active(minutes(), settings.getString(ScreensaverIdle.STYLE_KEY, ScreensaverIdle.STYLE_AERIAL),
                settings.getString(FlipClockStyle.STYLE_KEY, ""));
    }

    /** A picture turns the screensaver on with its last start time; Off keeps that time for later. */
    private void choose(ScreensaverLook look) {
        if (look == active()) return;
        ProductEvents.send(getContext(), "screensaver_setting", "style", look == ScreensaverLook.OFF ? "off" : look.style);
        if (look.clock != null) ProductEvents.send(getContext(), "screensaver_setting", "clock_style", look.clock.key);
        SharedPreferences settings = settings();
        SharedPreferences.Editor edit = settings.edit();
        int current = minutes();
        if (look == ScreensaverLook.OFF) {
            if (current > 0) edit.putInt(KEY_LAST_MINUTES, current);
            edit.putInt(ScreensaverIdle.MINUTES_KEY, 0);
        } else {
            edit.putString(ScreensaverIdle.STYLE_KEY, look.style);
            if (look.clock != null) edit.putString(FlipClockStyle.STYLE_KEY, look.clock.key);
            if (current == 0) edit.putInt(ScreensaverIdle.MINUTES_KEY, chosenMinutes());
        }
        save(edit);
    }

    private void setMinutes(int minutes) {
        ProductEvents.send(getContext(), "screensaver_setting", "minutes", minutes);
        SharedPreferences.Editor edit = settings().edit().putInt(KEY_LAST_MINUTES, minutes);
        // While it is off this only sets the time for later; choosing a picture turns the screensaver on.
        if (minutes() > 0) edit.putInt(ScreensaverIdle.MINUTES_KEY, minutes);
        save(edit);
    }

    private void setBrightness(int step) {
        ProductEvents.send(getContext(), "screensaver_setting", "clock_brightness", step);
        save(settings().edit().putInt(FlipClockStyle.BRIGHTNESS_KEY, step));
    }

    private void save(SharedPreferences.Editor edit) {
        edit.putLong(Config.SETTINGS_REVISION_KEY, settings().getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
        refresh();
        showWords(shown);
    }

    private void refresh() {
        ScreensaverLook active = active();
        for (Card card : cards) card.style(card.look == active);
        refreshRows();
        stage.setDim(FlipClockStyle.dim(brightness()));
    }

    // ---- The remote -------------------------------------------------------------------------------------------

    /** Tabs, settings and pictures lie one above the other. Each key has one place to go, so focus never jumps. */
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
        if (back ? menu == null : code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN
                && code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return super.dispatchKeyEvent(event);
        View focus = findFocus();
        if (focus == null) return super.dispatchKeyEvent(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        boolean mirrored = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        boolean forward = code == (mirrored ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
        boolean sideways = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        int step = code == KeyEvent.KEYCODE_DPAD_DOWN || forward ? 1 : -1;
        boolean first = event.getRepeatCount() == 0;
        if (menu != null) {
            View next = sideways || back ? null : menu.getChildAt(menu.indexOfChild(focus) + step);
            if (next != null) next.requestFocus();
            else if (first && (back || sideways && !forward)) closeMenu(true);
            else if (!back && (!sideways || forward)) FocusBoundaryMotion.atBoundary();
        } else if (focus instanceof Card) {
            int at = cards.indexOf(focus) + step;
            if (sideways) {
                if (at >= 0 && at < cards.size()) cards.get(at).requestFocus();
                else FocusBoundaryMotion.atBoundary();
            } else if (step < 0 && first) focusRow(rows.size(), -1);
            else if (step > 0) FocusBoundaryMotion.atBoundary();
        } else if (sideways) {
            if (forward && first && focus != fullRow) openMenu((Row) focus);
            else if (!forward || focus == fullRow) FocusBoundaryMotion.atBoundary();
        } else if (first || step > 0 || focus != firstRow()) focusRow(rows.indexOf(focus), step);
        return true;
    }

    /** The next setting that applies to the previewed screensaver; past the ends lie the tabs and the pictures. */
    private void focusRow(int from, int step) {
        for (int i = from + step; i >= 0 && i < rows.size(); i += step) {
            if (rows.get(i).isEnabled()) { rows.get(i).requestFocus(); return; }
        }
        if (step < 0) host.focusTabs(); else focusCards();
    }

    private Row firstRow() {
        for (Row row : rows) if (row.isEnabled()) return row;
        return null;
    }

    // ---- Small helpers ----------------------------------------------------------------------------------------

    private int u(float value) { return Math.round(value * unit); }

    private String copy(String zh, String en) { return chinese ? zh : en; }

    private LinearLayout horizontal() { return row(LinearLayout.HORIZONTAL); }
    private LinearLayout vertical() { return row(LinearLayout.VERTICAL); }

    private LinearLayout row(int orientation) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(orientation);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        return row;
    }

    private TextView label(float size, int colour, Typeface face) {
        TextView text = new TextView(getContext());
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * unit);
        text.setTextColor(colour);
        text.setTypeface(face);
        text.setSingleLine(true);
        text.setIncludeFontPadding(false);
        return text;
    }

    /** TVs rarely carry a bold Chinese face, and the text then silently stays regular: thicken the strokes instead. */
    private void bold(TextView text, boolean on) {
        text.setTypeface(on ? medium : regular);
        text.getPaint().setFakeBoldText(on);
        text.invalidate();
    }

    private TextView hint(String text) {
        TextView hint = label(12, INK_SOFT, regular);
        hint.setText(text);
        return hint;
    }

    private GradientDrawable keycap() { return shape(0x14FFFFFF, 0x80DCE6F2, .8f, 5); }

    /** The Left and Right keys, drawn as one key cap. */
    private View arrowsKey() {
        LinearLayout key = horizontal();
        key.setGravity(Gravity.CENTER);
        key.setBackground(keycap());
        for (int i = 0; i < 2; i++) {
            ImageView arrow = new ImageView(getContext());
            arrow.setImageResource(R.drawable.ic_qs_chevron);
            arrow.setColorFilter(INK_LIGHT);
            if (i == 0) arrow.setRotation(180);
            key.addView(arrow, new LinearLayout.LayoutParams(u(11), u(11)));
        }
        key.setLayoutParams(new LinearLayout.LayoutParams(u(28), u(16)));
        return key;
    }

    private LinearLayout.LayoutParams beside(float gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(u(gap));
        return params;
    }

    private LinearLayout.LayoutParams below(float gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = u(gap);
        return params;
    }

    private LayoutParams at(int gravity, float width, float height, float side, float top) {
        LayoutParams params = new LayoutParams(u(width), u(height), gravity);
        params.setMarginStart(u(side));
        params.setMarginEnd(u(side));
        params.topMargin = u(top);
        return params;
    }

    private GradientDrawable shape(int fill, int border, float stroke, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius * unit);
        if (border != 0) shape.setStroke(Math.max(1, Math.round(stroke * unit)), border);
        return shape;
    }
}
