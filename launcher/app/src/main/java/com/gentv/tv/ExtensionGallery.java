package com.gentv.tv;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import com.gentv.tv.ExtensionArt.Group;
import com.gentv.tv.HomeContentSettingsActivity.StoreEntry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** A fixed preview stage and one window of real focusable cards. Never inflate the whole online catalogue. */
final class ExtensionGallery extends ExtensionScreen {
    private static final int MANAGEMENT_TOP = 384;
    private static final int ROW_HEIGHT = 126;
    private static final int ROW_SPACING = 11;
    private static final int COVER_WINDOW = 6;

    private final List<StoreEntry> all = new ArrayList<>(), entries = new ArrayList<>();
    private final List<View> cards = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();
    private GalleryTabs tabs;
    private VerticalGridView managementRows;
    private TextView settings, retry;
    private Group group = Group.ALL;
    private int selected, first;
    private boolean rebuilding, interacted;
    private Preview preview;
    private TextView eyebrow, name, summary, caption, counter;
    private LinearLayout keys;
    private int keyMode;
    private View meter;
    private final Drawable backdrop;

    ExtensionGallery(HomeContentSettingsActivity page) {
        super(page);
        backdrop = new LayerDrawable(new Drawable[]{
                new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0xf005101f, 0x6508182c, 0x30071525}),
                new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xb0030b19, 0x10030b19, 0x2005101f, 0xe0050e1a, 0xff060e19})
        });
    }

    void submit(List<StoreEntry> items) {
        // Discovery and the catalogue arrive separately. Restore by group and app, not by tab index.
        boolean onSettings = settings != null && settings.isFocused();
        boolean onRetry = retry != null && retry.isFocused();
        boolean onTabs = interacted && tabs != null && tabs.hasFocus();
        String key = !interacted || entries.isEmpty() ? null : entries.get(selected).focusKey();
        all.clear();
        all.addAll(items);
        Collections.sort(all, (a, b) -> a.art.compareTo(b.art));
        groups.clear();
        for (Group g : Group.values()) if (available(g)) groups.add(g);
        if (!groups.contains(group)) group = Group.ALL;
        rebuilding = true;
        removeAllViews();
        header();
        populate(key);
        if (onSettings) settings.requestFocus();
        else if (onRetry && retry != null) retry.requestFocus();
        else if (onTabs || !focusContent()) tabs.focusSelected();
        updateKeys();
    }

    private boolean available(Group g) {
        if (g == Group.ALL || g == Group.MINE) return true;
        for (StoreEntry e : all) if (g == Group.UPDATES ? page.updatable(e) : e.art.group == g) return true;
        return false;
    }

    private void populate(String key) {
        entries.clear();
        List<StoreEntry> enabled = new ArrayList<>();
        for (StoreEntry e : all) {
            if (mine()) {
                if (e.installed != null) (page.active(e) ? enabled : entries).add(e);
            } else if (group == Group.UPDATES) {
                if (page.updatable(e)) entries.add(e);
            } else if (group == Group.ALL || group == e.art.group) entries.add(e);
        }
        entries.addAll(enabled);
        selected = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).focusKey().equals(key)) { selected = i; break; }
        }
        first = Math.max(0, Math.min(selected - COVER_WINDOW + 1, entries.size() - COVER_WINDOW));
        rebuild();
    }

    private boolean mine() { return group == Group.MINE; }
    /** Installed apps are managed in rows; everything to discover is a shelf of covers. */
    private boolean rows() { return mine() || group == Group.UPDATES; }
    private void rebuild() {
        rebuilding = true;
        if (preview != null) preview.cancel();
        preview = null;
        // Keep the capsule attached, focused and animating while the page below changes.
        removeViews(1, getChildCount() - 1);
        cards.clear();
        managementRows = null;
        retry = null;
        setBackground(rows() ? new android.graphics.drawable.ColorDrawable(0xdd06101e) : backdrop);
        keys = hints();
        keyMode = -1;
        if (entries.isEmpty()) {
            empty();
        } else {
            if (rows()) management(); else discovery();
            counter = put(text("", 26, WHITE, 1), 1490, 964, 60, 64);
            counter.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            put(text(String.format(Locale.ROOT, "%02d", entries.size()), 26, MUTED, 1), 1770, 964, 65, 64);
            put(new View(page), 1566, 994, 188, 4).setBackgroundColor(0x38ffffff);
            meter = put(new View(page), 1566, 994, 188, 4);
            meter.setBackgroundColor(0xffdeedff);
            if (rows()) renderManagementRows(); else renderWindow();
            updateSelection();
        }
        rebuilding = false;
        updateKeys();
    }

    private void header() {
        int count = 0, updates = 0;
        for (StoreEntry e : all) {
            if (e.installed != null) count++;
            if (page.updatable(e)) updates++;
        }
        String[] labels = new String[groups.size()];
        int[] icons = new int[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            labels[i] = g == Group.MINE ? page.getString(g.label, count)
                    : g == Group.UPDATES ? page.getString(g.label, updates) : str(g.label);
            icons[i] = g.icon;
        }
        FrameLayout bar = put(new FrameLayout(page), 100, GalleryTabs.TOP * 2, 1720,
                Math.round(GalleryTabs.HEIGHT * 2));
        settings = button(str(page.displayOn() ? R.string.ext_display : R.string.ext_paused),
                29, 276, page::displaySettings);
        Drawable gear = androidx.core.content.ContextCompat.getDrawable(page, R.drawable.ic_qs_system);
        if (gear != null) {
            gear = gear.mutate();
            gear.setBounds(0, 0, px(32), px(32));
            settings.setCompoundDrawables(gear, null, null, null);
            settings.setCompoundDrawablePadding(px(14));
        }
        fit(settings, 29, 228);
        settings.setPadding(px(26), 0, px(26), 0);
        settings.setOnFocusChangeListener((v, focused) -> paintSettings(focused));
        paintSettings(false);
        settings.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
        tabs = new GalleryTabs(page, labels, icons, medium, ScreensaverPage.unit(page), page.animateFocus(),
                groups.indexOf(group), px(1720 - 32) - settings.getMeasuredWidth(), new GalleryTabs.Listener() {
            @Override public void onTab(int index) {
                if (rebuilding) return;
                group = groups.get(index);
                populate(null);
            }
            @Override public boolean onEnter(int index, boolean below) { return focusContent(); }
        });
        bar.addView(tabs, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL));
        bar.addView(settings, new LayoutParams(LayoutParams.WRAP_CONTENT, px(60),
                Gravity.END | Gravity.CENTER_VERTICAL));
    }

    private void paintSettings(boolean focused) {
        int ink = focused ? DARK : LIGHT;
        settings.setTextColor(ink);
        settings.setBackground(shape(focused ? FOCUS : 0x16ffffff, 30, focused ? 0 : 0x22ffffff, 2));
        Drawable gear = settings.getCompoundDrawables()[0];
        if (gear != null) androidx.core.graphics.drawable.DrawableCompat.setTint(gear, ink);
    }

    private boolean focusContent() {
        if (managementRows != null) return managementRows.requestFocus();
        return !cards.isEmpty() && cards.get(selected - first).requestFocus();
    }

    private boolean inHeader() {
        return tabs.hasFocus() || settings.isFocused() || retry != null && retry.isFocused();
    }

    private void discovery() {
        eyebrow = put(text("", 29, MUTED, 1), 100, 240, 800, 46);
        name = put(text("", titleSize, WHITE, 1), 98, 298, 840, 96);
        bold(name, true);
        summary = put(text("", 29, LIGHT, 3), 100, 422, 800, 126);
        summary.setGravity(Gravity.TOP);
        summary.setLineSpacing(px(6), 1);
        preview = put(new Preview(), 1020, 180, 800, 450);
        caption = put(text("", 24, MUTED, 1), 1020, 638, 800, 42);
        caption.setGravity(Gravity.CENTER);
        if (page.unavailable()) {
            retry = button(str(R.string.ext_catalog_retry), 25, 173, page::retryCatalog);
            put(retry, 100, 554, 173, 64);
        }
    }

    private void management() {
        bold(put(text(str(mine() ? R.string.ext_mine : R.string.ext_updates_title), titleSize, WHITE, 1), 100, 194, 1300, 94), true);
        String note = !mine() ? str(R.string.ext_updates_note) : page.blocked() ? str(R.string.home_content_child_disabled)
                : !page.displayOn() ? str(R.string.ext_restore_note)
                : page.getString(R.string.ext_mine_note, entries.size(), page.activeCount());
        put(text(note, 28, MUTED, 2), 100, 290, 1720, 83);
    }

    private void empty() {
        int heading = mine() ? R.string.home_content_empty : page.loading() ? R.string.ext_catalog_loading
                : page.unavailable() ? R.string.ext_catalog_unavailable : R.string.ext_catalog_empty;
        put(text(str(heading), 64, WHITE, 2), 100, 286, 1660, 150);
        if (mine() || page.unavailable()) {
            put(text(str(mine() ? R.string.ext_empty_mine_hint : R.string.ext_catalog_unavailable_hint),
                    29, MUTED, 3), 100, 432, 1450, 146);
        }
        if (mine() || !page.loading()) {
            TextView action = button(str(mine() ? R.string.ext_discover : R.string.ext_catalog_retry),
                    29, 420, () -> {
                        if (mine()) {
                            tabs.select(0);
                            focusContent();
                        } else page.retryCatalog();
                    });
            put(action, 100, 630, 420, 80);
            cards.add(action);
        }
    }

    private void renderWindow() {
        for (int i = first; i < Math.min(first + COVER_WINDOW, entries.size()); i++) {
            cards.add(createCard(i));
        }
    }

    private void renderManagementRows() {
        VerticalGridView grid = new VerticalGridView(page);
        managementRows = grid;
        grid.setNumColumns(1);
        grid.setVerticalSpacing(px(ROW_SPACING));
        grid.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        grid.setWindowAlignmentOffsetPercent(BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED);
        grid.setWindowAlignmentOffset(px(540 - MANAGEMENT_TOP));
        grid.setItemAlignmentOffsetPercent(50f);
        grid.setItemAnimator(null);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setVerticalScrollBarEnabled(false);
        grid.setAdapter(new RecyclerView.Adapter<ManagementRow>() {
            @Override public ManagementRow onCreateViewHolder(android.view.ViewGroup parent, int type) {
                FrameLayout card = newCard();
                RecyclerView.LayoutParams params = grid.getLayoutManager().generateDefaultLayoutParams();
                params.width = LayoutParams.MATCH_PARENT;
                params.height = px(ROW_HEIGHT);
                card.setLayoutParams(params);
                return new ManagementRow(card);
            }

            @Override public void onBindViewHolder(ManagementRow holder, int position) {
                StoreEntry entry = entries.get(position);
                FrameLayout card = (FrameLayout) holder.itemView;
                card.removeAllViews();
                bindCard(card, entry);
                row(card, entry);
            }

            @Override public int getItemCount() { return entries.size(); }
        });
        grid.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override public void onChildViewHolderSelected(RecyclerView parent, RecyclerView.ViewHolder holder,
                                                            int position, int subposition) {
                if (managementRows != grid || position < 0 || position >= entries.size() || position == selected) return;
                selected = position;
                updateSelection();
                updateKeys();
            }
        });
        grid.setSelectedPosition(selected);
        put(grid, 100, MANAGEMENT_TOP, 1720, 4 * ROW_HEIGHT + 3 * ROW_SPACING);
    }

    private static final class ManagementRow extends RecyclerView.ViewHolder {
        ManagementRow(FrameLayout card) { super(card); }
    }

    /** A remote repeat only needs one new cover. Keep the other views and their decoded art. */
    private void slide(int step, int entering) {
        removeView(cards.remove(step > 0 ? 0 : cards.size() - 1));
        first += step;
        for (int i = 0; i < cards.size(); i++) {
            LayoutParams lp = (LayoutParams) cards.get(i).getLayoutParams();
            int slot = step > 0 ? i : i + 1;
            lp.leftMargin = px(100 + 290 * slot + 129 - 960);
            cards.get(i).setLayoutParams(lp);
        }
        cards.add(entering - first, createCard(entering));
    }

    private View createCard(int index) {
        StoreEntry e = entries.get(index);
        FrameLayout card = newCard();
        bindCard(card, e);
        tile(card, e, index - first);
        OnFocusChangeListener decorate = card.getOnFocusChangeListener();
        card.setOnFocusChangeListener((v, focused) -> {
            decorate.onFocusChange(v, focused);
            if (focused && !rebuilding) {
                if (selected != index) {
                    selected = index;
                    updateSelection();
                }
            }
        });
        return card;
    }

    private FrameLayout newCard() {
        FrameLayout card = new FrameLayout(page);
        card.setClipChildren(false);
        card.setFocusable(true);
        CompatApi.disableDefaultFocusHighlight(card);
        return card;
    }

    private void bindCard(FrameLayout card, StoreEntry e) {
        card.setContentDescription(e.name + (e.installed == null ? "" : ", " + page.status(e))
                + (page.updatable(e) ? ", " + str(R.string.ext_update_available) : ""));
        card.setOnClickListener(v -> {
            if (!v.isFocused()) v.requestFocus();
            page.showDetail(e);
        });
    }

    private LayoutParams at(int x, int y, int w, int h) {
        LayoutParams lp = new LayoutParams(px(w), px(h));
        lp.leftMargin = px(x);
        lp.topMargin = px(y);
        return lp;
    }

    private void tile(FrameLayout card, StoreEntry e, int k) {
        put(card, 100 + 290 * k, 710, 258, 224);
        View image = cover(e);
        CompatApi.roundClip(image, px(20));
        card.addView(image, at(0, 0, 258, 154));
        View edge = new View(page);
        edge.setBackground(shape(0, 20, 0x24ffffff, 2));
        card.addView(edge, at(0, 0, 258, 154));
        View ring = new View(page);
        ring.setBackground(shape(0, 30, FOCUS, 4));
        ring.setVisibility(INVISIBLE);
        card.addView(ring, at(-10, -10, 278, 174));
        // Only marks that Android 5's own fonts have.
        String badge = e.installed == null ? "" : !page.displayOn() || page.blocked() ? "Ⅱ  "
                : page.updatable(e) ? "↑  " : page.active(e) ? "✓  " : "○  ";
        TextView label = text(badge + e.name, 27, MUTED, 1);
        if (!badge.isEmpty()) {
            android.text.SpannableString line = new android.text.SpannableString(label.getText());
            line.setSpan(new android.text.style.ForegroundColorSpan(!page.displayOn() || page.blocked()
                    ? MUTED : page.updatable(e) ? 0xff9ccbff : page.active(e) ? 0xff7de8c2 : 0xffffce83), 0, 1, 0);
            label.setText(line);
        }
        label.setGravity(Gravity.CENTER);
        fit(label, 27, 252);
        card.addView(label, at(0, 182, 258, 40));
        card.setOnFocusChangeListener((v, focused) -> {
            ring.setVisibility(focused ? VISIBLE : INVISIBLE);
            page.animateScale(card, focused ? 1.03f : 1f);
            label.setTextColor(focused ? WHITE : MUTED);
            bold(label, focused);
        });
    }

    private void row(FrameLayout card, StoreEntry e) {
        View image = cover(e);
        CompatApi.roundClip(image, px(14));
        card.addView(image, at(30, 22, 138, 82));
        TextView label = text(e.name, 29, LIGHT, 1);
        label.setTypeface(medium);
        card.addView(label, at(200, 0, 508, 126));
        TextView status = text(page.updatable(e) ? page.versions(e) : page.status(e), 28, MUTED, 1);
        fit(status, 28, 390);
        card.addView(status, at(735, 0, 395, 126));
        TextView next = text(str(page.updatable(e) ? R.string.ext_action_update : page.action(e)) + "    ›", 28, WHITE, 1);
        fit(next, 28, 518);
        next.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        card.addView(next, at(1140, 0, 532, 126));
        card.setOnFocusChangeListener((v, focused) -> {
            v.setBackground(shape(focused ? FOCUS : 0x1affffff, 26, focused ? 0 : 0x1fffffff, 2));
            label.setTextColor(focused ? DARK : WHITE);
            next.setTextColor(focused ? DARK : WHITE);
            status.setTextColor(focused ? 0xff475665 : MUTED);
        });
        card.getOnFocusChangeListener().onFocusChange(card, card.isFocused());
    }

    private void updateSelection() {
        int n = entries.size();
        counter.setText(String.format(Locale.ROOT, "%02d", selected + 1));
        LayoutParams lp = (LayoutParams) meter.getLayoutParams();
        lp.width = px(188) * (selected + 1) / n;
        lp.leftMargin = px(1566 - 960) + lp.width / 2;
        meter.setLayoutParams(lp);
        if (rows()) return;
        StoreEntry e = entries.get(selected);
        String state = page.blocked() ? str(R.string.ext_blocked)
                : page.updatable(e) ? str(R.string.ext_update_available) : e.installed != null ? page.status(e)
                : page.requiresNewerAndroid(e) ? str(R.string.ext_incompatible_android)
                : e.art.group == Group.ALL ? "" : str(e.art.group.label);
        boolean editorial = e.art.headline != 0;
        String identity = editorial ? e.name : source(e);
        eyebrow.setText(state.isEmpty() ? identity : identity + "   ·   " + state);
        name.setText(editorial ? str(e.art.headline) : e.name);
        fit(name, titleSize, 830);
        summary.setText(page.unavailable() ? str(R.string.ext_offline) : intro(e));
        int index = ExtensionCatalog.Shot.preferred(e.screenshots);
        preview.display(e, index, 800, true);
        if (e.screenshots.isEmpty()) caption.setText(R.string.ext_badge_local);
        else {
            ExtensionCatalog.Shot shot = e.screenshots.get(index);
            caption.setText(shot.surface == ExtensionCatalog.Shot.Surface.HOME ? R.string.ext_preview_home
                    : shot.surface == ExtensionCatalog.Shot.Surface.APP ? R.string.ext_preview_app : R.string.ext_preview);
        }
    }

    private void updateKeys() {
        int mode = retry != null && retry.isFocused() ? 3 : inHeader() || entries.isEmpty() ? 0
                : rows() && selected > 0 ? 2 : 1;
        if (keyMode == mode) return;
        keyMode = mode;
        keys.removeAllViews();
        if (mode == 3) {
            hint(keys, "OK", R.string.ext_catalog_retry);
            hint(keys, "↑", R.string.ext_categories);
            hint(keys, "↓", R.string.ext_browse);
        } else if (mode == 0) {
            hint(keys, "OK", R.string.ext_select);
            hint(keys, "←  →", R.string.ext_categories);
            hint(keys, "↓", R.string.ext_browse);
        } else {
            hint(keys, "OK", mine() ? R.string.ext_manage : R.string.ext_details);
            hint(keys, rows() ? "↑  ↓" : "←  →", R.string.ext_browse);
            if (!rows() || selected == 0) hint(keys, "↑", retry == null ? R.string.ext_categories : R.string.ext_catalog_retry);
        }
    }

    private void move(int step) {
        int next = selected + step;
        if (next < 0 || next >= entries.size()) return;
        if (next < first || next >= first + COVER_WINDOW) {
            slide(step, next);
        }
        cards.get(next - first).requestFocus();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        interacted = true;
        return super.dispatchTouchEvent(event);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) interacted = true;
        int key = event.getKeyCode();
        if (event.getAction() != KeyEvent.ACTION_DOWN || key < KeyEvent.KEYCODE_DPAD_UP
                || key > KeyEvent.KEYCODE_DPAD_RIGHT) return super.dispatchKeyEvent(event);
        boolean up = key == KeyEvent.KEYCODE_DPAD_UP, down = key == KeyEvent.KEYCODE_DPAD_DOWN;
        int step = key == KeyEvent.KEYCODE_DPAD_LEFT || up ? -1 : 1;
        if (tabs.hasFocus()) {
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT && mine()) settings.requestFocus();
            else return super.dispatchKeyEvent(event);
        } else if (settings.isFocused() || retry != null && retry.isFocused()) {
            if (down) focusContent();
            else if (settings.isFocused() ? key == KeyEvent.KEYCODE_DPAD_LEFT : up) tabs.focusSelected();
        } else if (up && (!rows() || selected == 0)) {
            if (retry != null) retry.requestFocus();
            else tabs.focusSelected();
        } else if (managementRows != null && (up || down)) {
            if (selected + step >= 0 && selected + step < entries.size()) return super.dispatchKeyEvent(event);
        } else if (!rows() && !up && !down) move(step);
        return true;
    }

    @Override public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        if (!rebuilding && keys != null) updateKeys();
    }

    boolean backToContent() {
        return inHeader() && focusContent();
    }
}
