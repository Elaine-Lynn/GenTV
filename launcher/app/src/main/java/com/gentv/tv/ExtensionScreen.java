package com.gentv.tv;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.gentv.tv.HomeContentSettingsActivity.InstalledArtwork;
import com.gentv.tv.HomeContentSettingsActivity.StoreEntry;

/** Shared 16:9 design coordinates. Keep the entire focus outline inside the TV safe area at any density. */
class ExtensionScreen extends FrameLayout {
    static final int WHITE = Color.WHITE, DARK = 0xff121418, LIGHT = 0xfff5f7fa;
    static final int MUTED = 0xc2dce6f2, FOCUS = 0xf7ffffff;
    final int titleSize;
    final HomeContentSettingsActivity page;
    final float scale;
    final Typeface medium, regular;

    ExtensionScreen(HomeContentSettingsActivity page) {
        super(page);
        this.page = page;
        // Two of these design pixels are one gallery unit.
        scale = ScreensaverPage.unit(page) / 2f;
        titleSize = "zh".equals(CompatApi.locale(getResources().getConfiguration()).getLanguage()) ? 74 : 64;
        medium = UiFont.get(page, R.string.font_medium);
        regular = UiFont.get(page, R.string.font_regular);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setClipChildren(false);
        setClipToPadding(false);
    }

    int px(int n) { return Math.round(n * scale); }
    String str(int res) { return page.getString(res); }

    <T extends View> T put(T view, int x, int y, int w, int h) {
        addView(view, screenPosition(x, y, w, h));
        return view;
    }

    LayoutParams screenPosition(int x, int y, int w, int h) {
        LayoutParams lp = new LayoutParams(px(w), px(h), Gravity.CENTER);
        lp.leftMargin = px(x + w / 2 - 960);
        lp.topMargin = px(y + h / 2 - 540);
        return lp;
    }

    TextView text(String value, int size, int color, int lines) {
        TextView v = new TextView(page);
        v.setTypeface(regular);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        v.setText(value);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        v.setIncludeFontPadding(false);
        v.setMaxLines(lines);
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    void fit(TextView v, int size, int space) {
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        float width = v.getPaint().measureText(v.getText().toString());
        if (width > px(space)) v.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                Math.max(px(23), px(size) * px(space) / width));
    }

    GradientDrawable shape(int color, int radius, int border, int thickness) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radius));
        if (border != 0) d.setStroke(Math.max(1, px(thickness)), border);
        return d;
    }

    void bold(TextView label, boolean enabled) {
        label.setTypeface(enabled ? medium : regular);
        label.getPaint().setFakeBoldText(enabled);
        label.invalidate();
    }

    void title() {
        ImageView logo = new ImageView(page);
        logo.setImageResource(R.drawable.ic_home_brand_mark);
        put(logo, 100, 90, 40, 40);
        TextView name = text(str(R.string.ext_store_title), 36, WHITE, 1);
        name.setTypeface(medium);
        fit(name, 36, 332);
        put(name, 154, 70, 336, 80);
    }

    TextView button(String label, int size, int width, Runnable click) {
        TextView v = text(label, size, WHITE, 1);
        v.setTypeface(medium);
        fit(v, size, width - 34);
        v.setGravity(Gravity.CENTER);
        v.setFocusable(true);
        CompatApi.disableDefaultFocusHighlight(v);
        v.setOnClickListener(ignored -> click.run());
        v.setOnFocusChangeListener((view, focused) -> paintButton(v, focused));
        paintButton(v, false);
        return v;
    }

    void paintButton(TextView button, boolean focused) {
        button.setTextColor(focused ? DARK : LIGHT);
        button.setBackground(shape(focused ? FOCUS : 0x1affffff, 36, focused ? 0 : 0x1fffffff, 2));
    }

    final class Cover extends ImageView {
        private final int width, height, pad = px(15);
        private final Drawable placeholder;
        private StoreEntry entry;
        private boolean remoteReady;
        private boolean localReady;
        private final ListArtworkRequests.Binding<Bitmap> remote = new ListArtworkRequests.Binding<>(bitmap -> {
            remoteReady = true;
            cancelLocal();
            applyCover(this, bitmap, bitmap.getWidth() > bitmap.getHeight() * 1.2f, pad);
        });
        private final ListArtworkRequests.Binding<InstalledArtwork> local = new ListArtworkRequests.Binding<>(art -> {
            if (!remoteReady) {
                localReady = true;
                applyCover(this, art.bitmap, art.banner, pad);
            }
        });

        Cover(int width, int height, int radius) {
            super(page);
            this.width = Math.max(1, px(width));
            this.height = Math.max(1, px(height));
            setBackgroundColor(0xff324766);
            setImageResource(R.drawable.ic_qs_extensions);
            placeholder = getDrawable();
            CompatApi.roundClip(this, px(radius));
        }

        void bind(StoreEntry entry) {
            reset();
            this.entry = entry;
            setCoverScale(this, false, pad);
            setImageDrawable(placeholder);
            page.loadCover(entry.iconUrl, 258, remote);
            if (getWindowToken() != null) loadLocal();
        }

        void loadLocal() {
            if (entry != null && !remoteReady && !localReady) page.loadInstalledArtwork(entry, width, height, local);
        }

        private void cancelLocal() { local.reset(); }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            loadLocal();
        }

        @Override protected void onDetachedFromWindow() {
            cancelLocal();
            super.onDetachedFromWindow();
        }

        void reset() {
            remote.reset();
            cancelLocal();
            entry = null;
            remoteReady = false;
            localReady = false;
        }
    }

    static void applyCover(ImageView image, Bitmap bitmap, boolean crop, int pad) {
        setCoverScale(image, crop, pad);
        image.setImageBitmap(bitmap);
    }

    private static void setCoverScale(ImageView image, boolean crop, int pad) {
        image.setScaleType(crop ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        int inset = crop ? 0 : pad;
        if (image.getPaddingTop() != inset) image.setPadding(0, inset, 0, inset);
    }

    LinearLayout hints() {
        LinearLayout row = new LinearLayout(page);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return put(row, 100, 965, 1350, 64);
    }

    void hint(LinearLayout row, String key, int label) {
        TextView keycap = text(key, 21, LIGHT, 1);
        keycap.setGravity(Gravity.CENTER);
        keycap.setTypeface(medium, Typeface.BOLD);
        keycap.setPadding(px(7), 0, px(7), 0);
        keycap.setMinWidth(px(46));
        keycap.setBackground(shape(0x14ffffff, 10, 0x80dce6f2, 2));
        row.addView(keycap, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(32)));
        TextView message = text(str(label), 24, MUTED, 1);
        message.setPadding(px(14), 0, px(30), 0);
        row.addView(message);
    }

    String intro(StoreEntry entry) {
        if (!entry.presentation.intro.isEmpty()) return entry.presentation.intro;
        return entry.listed && !entry.subtitle.isEmpty() ? entry.subtitle : entry.description;
    }

    String source(StoreEntry e) {
        return str(!e.listed ? R.string.ext_badge_local
                : e.official ? R.string.ext_badge_official : R.string.ext_badge_community);
    }

    /** A screenshot always retains its original aspect ratio. Never bind to an app for a store preview. */
    final class Preview extends FrameLayout {
        private final TextView message;
        private final ImageView image;
        private final ListArtworkRequests.Binding<InstalledArtwork> local;
        private Runnable pending;
        private java.util.concurrent.Future<?> task;
        private String shownRequest;

        Preview() {
            super(page);
            setBackground(shape(0xb00d1b2c, 36, 0, 0));
            CompatApi.roundClip(this, px(36));
            message = text("", 25, MUTED, 2);
            message.setGravity(Gravity.CENTER);
            addView(message);
            image = new ImageView(page);
            local = new ListArtworkRequests.Binding<>(art -> image.setImageBitmap(art.bitmap));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(image);
            View edge = new View(page);
            edge.setBackground(shape(0, 36, 0x47ffffff, 2));
            addView(edge);
        }

        void display(StoreEntry e, int index, int width, boolean defer) {
            ExtensionCatalog.Shot shot = e.screenshots.isEmpty() ? null : e.screenshots.get(index);
            String request = shot == null ? "local:" + HomeContentSettingsActivity.installedArtworkKey(e)
                    : shot.url + '\n' + shot.caption;
            if (defer && request.equals(shownRequest)) return;
            cancel();
            shownRequest = request;
            if (!defer || shot == null && e.installed == null) image.setImageDrawable(null);
            image.setContentDescription(shot == null ? null : shot.caption);
            image.setAlpha(1f);
            message.setText("");
            if (shot == null) {
                page.loadInstalledArtwork(e, Math.max(1, px(width)), Math.max(1, px(width * 9 / 16)), local);
                return;
            }
            if (image.getDrawable() == null) message.setText(e.name);
            pending = () -> {
                pending = null;
                task = page.loadShot(shot.url, width, image, message);
            };
            if (defer && !page.cached(shot.url)) postDelayed(pending, 145);
            else pending.run();
        }

        void cancel() {
            if (pending != null) removeCallbacks(pending);
            pending = null;
            shownRequest = null;
            if (task != null) task.cancel(false);
            task = null;
            local.reset();
            image.setTag(null);
            image.animate().cancel();
        }

        @Override protected void onDetachedFromWindow() {
            cancel();
            super.onDetachedFromWindow();
        }
    }
}
