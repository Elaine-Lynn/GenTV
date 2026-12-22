package com.gentv.tv;

import android.app.Dialog;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.gentv.tv.HomeContentSettingsActivity.StoreEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Actions stay on the left. Up/down steps through real captures without taking focus from an action. */
final class ExtensionDetail extends ExtensionScreen {
    private final StoreEntry entry;
    private final Dialog dialog;
    private final List<TextView> actions = new ArrayList<>();
    private final Preview preview;
    private final TextView caption;
    private final LinearLayout dots;
    private int shot;

    ExtensionDetail(HomeContentSettingsActivity page, StoreEntry entry) {
        super(page);
        this.entry = entry;
        dialog = new TvDialog(page, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ImageView background = new ImageView(page);
        background.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ImageView wallpaper = page.findViewById(R.id.extWallpaper);
        if (wallpaper.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) {
            background.setImageBitmap(((android.graphics.drawable.BitmapDrawable) wallpaper.getDrawable()).getBitmap());
        }
        addView(background, new LayoutParams(-1, -1));
        View scrim = new View(page);
        scrim.setBackgroundColor(0xe506101e);
        addView(scrim, new LayoutParams(-1, -1));
        title();
        // A compact masthead keeps the app identity, source and download size in one place.
        ImageView mark = cover(entry);
        CompatApi.roundClip(mark, px(19));
        put(mark, 100, 235, 144, 84);
        String identity = source(entry);
        boolean update = page.updatable(entry);
        if (update) identity += "   ·   " + str(R.string.ext_update_available);
        else if (entry.installed != null) identity += "   ·   " + page.status(entry);
        else if (entry.apk != null) identity += "   ·   " + Formatter.formatShortFileSize(page, entry.apk.size);
        put(text(identity, 27, MUTED, 1), 268, 244, 515, 66);
        TextView name = text(entry.name, titleSize, WHITE, 1);
        bold(name, true);
        fit(name, titleSize, 692);
        put(name, 97, 349, 704, 100);
        TextView summary = put(text(intro(entry), 31, LIGHT, 3), 100, 472, 694, 139);
        summary.setGravity(Gravity.TOP);
        summary.setLineSpacing(px(7), 1);

        boolean blocked = page.blocked();
        boolean incompatible = page.requiresNewerAndroid(entry) && (entry.installed == null || entry.update);
        String requirement = incompatible ? page.androidRequirement(entry.apk.minSdk) : "";
        if (blocked) {
            add(R.string.ext_blocked, () -> page.showFullText(entry.name, str(R.string.home_content_child_disabled)));
        } else if (entry.installed == null && entry.apk == null) {
            add(R.string.ext_unavailable, () -> page.showFullText(entry.name, str(R.string.ext_missing)));
        } else if (entry.installed == null && incompatible) {
            add(R.string.ext_incompatible_android, () -> page.showFullText(entry.name, requirement));
        } else {
            if (update) add(R.string.ext_action_update, () -> {
                dialog.dismiss();
                page.update(entry);
            });
            // Three actions fit. Beside an update, opening the app gives way to a step that is still missing.
            if (!update || !page.active(entry)) add(page.action(entry), () -> page.confirmAdd(entry, dialog));
        }
        if (entry.installed != null && !blocked && actions.size() < 2) add(R.string.ext_action_open_app, () -> {
            dialog.dismiss();
            page.openApp(entry);
        });
        boolean canStop = page.allowed(entry) && !blocked;
        if (entry.listed || canStop) {
            add(canStop ? R.string.ext_options : R.string.ext_more,
                    () -> page.showFullText(entry.name, fullDescription(),
                            canStop ? () -> page.confirmStop(entry, dialog) : null));
        }
        // Keep consent and prerequisites visible before the primary action, even when About stays closed.
        List<String> notices = new ArrayList<>();
        if (blocked) notices.add(str(R.string.home_content_child_disabled));
        else if (entry.installed == null && entry.apk == null) notices.add(str(R.string.ext_missing));
        else if (entry.installed == null && incompatible) notices.add(requirement);
        else {
            if (incompatible) notices.add(page.getString(R.string.ext_update_android_requirement, requirement));
            if (update) notices.add(page.getString(R.string.ext_update_notice, page.versions(entry),
                    Formatter.formatShortFileSize(page, entry.apk.size)));
            if (entry.art == ExtensionArt.QISHUI_MUSIC_TV) notices.add(str(R.string.ext_music_needs));
            if (entry.installed == null) {
                if (entry.art == ExtensionArt.LOCALSEND) notices.add(str(R.string.ext_lan_needs));
                if (entry.art == ExtensionArt.YUN_GALLERY) notices.add(str(R.string.ext_album_needs));
                if (entry.art == ExtensionArt.XINGXUAN_TV) notices.add(str(R.string.ext_store_needs));
                notices.add(str(R.string.ext_add_disclosure));
            } else if (!page.allowed(entry)) notices.add(str(R.string.ext_enable_disclosure));
            else if (!page.onFirstRow(entry)) notices.add(str(page.afterAddNote(false)));
        }
        TextView disclosure = put(text(TextUtils.join("\n", notices), 25, MUTED, 4), 100, 750, 706, 156);
        disclosure.setGravity(Gravity.TOP);
        disclosure.setLineSpacing(px(5), 1);

        preview = put(new Preview(), 842, 209, 978, 550);
        caption = put(text("", 25, MUTED, 2), 842, 774, 758, 78);
        dots = put(new LinearLayout(page), 1600, 774, 220, 78);
        dots.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout help = hints();
        hint(help, "OK", R.string.ext_select);
        if (actions.size() > 1) hint(help, "←  →", R.string.ext_action);
        if (entry.screenshots.size() > 1) {
            hint(help, "↑  ↓", R.string.ext_switch_shot);
            dots.setOnClickListener(v -> showShot(shot + 1));
            dots.setFocusable(false);
            preview.setOnClickListener(v -> showShot(shot + 1));
            preview.setFocusable(false);
        }
        hint(help, "↩", R.string.watchdog_back);
        showShot(ExtensionCatalog.Shot.preferred(entry.screenshots));
    }

    private String fullDescription() {
        List<String> lines = new ArrayList<>();
        if (!entry.description.isEmpty()) lines.add(entry.description);
        if (!entry.tags.isEmpty()) lines.add(entry.tags);
        if (!entry.homeShows.isEmpty()) lines.add(str(R.string.ext_shows_title) + "\n" + TextUtils.join(" · ", entry.homeShows));
        List<String> details = new ArrayList<>();
        if (!entry.author.isEmpty()) details.add(entry.author);
        if (!entry.versionName.isEmpty()) details.add(entry.listed
                ? page.getString(R.string.ext_repo_release, entry.versionName) : entry.versionName);
        if (entry.apk != null && entry.installed == null) {
            String size = Formatter.formatShortFileSize(page, entry.apk.size);
            details.add(page.getString(R.string.ext_short_source, size));
        }
        ExtensionCatalog.Repository repo = entry.repository;
        if (repo != null) {
            details.add(repo.url);
            if (!repo.license.isEmpty()) details.add(page.getString(R.string.ext_repo_license, repo.license));
            if (repo.detailed) details.add(page.getString(R.string.ext_repo_stats, repo.stars, repo.forks));
            if (repo.pushedAt.length() >= 10) {
                details.add(page.getString(R.string.ext_repo_updated, repo.pushedAt.substring(0, 10)));
            }
        }
        if (!details.isEmpty()) lines.add(TextUtils.join("\n", details));
        return TextUtils.join("\n\n", lines);
    }

    private void add(int label, Runnable click) {
        int index = actions.size();
        boolean update = page.updatable(entry);   // a short first word, and room for a longer second one
        int width = index == 0 ? update ? 226 : 320 : index == 1 ? update ? 268 : 174 : 152;
        int x = index == 0 ? 100 : index == 1 ? update ? 344 : 438 : 630;
        TextView button = button(str(label), 29, width, click);
        put(button, x, 638, width, 78);
        actions.add(button);
    }

    private void showShot(int index) {
        int n = entry.screenshots.size();
        shot = n < 2 ? 0 : (index + n) % n;
        preview.display(entry, shot, 980, false);
        if (n == 0) return;
        ExtensionCatalog.Shot current = entry.screenshots.get(shot);
        caption.setText(current.caption);
        if (n == 1) return;
        dots.setContentDescription(String.format(Locale.ROOT, "%d / %d", shot + 1, n));
        dots.removeAllViews();
        for (int i = 0; i < n; i++) {
            View dot = new View(page);
            dot.setBackground(shape(shot == i ? WHITE : 0x66ffffff, 6, 0, 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(shot == i ? 34 : 11), px(11));
            lp.leftMargin = px(12);
            dots.addView(dot, lp);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (event.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);
        if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (entry.screenshots.size() > 1) showShot(shot + (key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1));
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int next = actions.indexOf(findFocus()) + (key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            if (next >= 0 && next < actions.size()) actions.get(next).requestFocus();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    void open() {
        dialog.setContentView(this);
        DialogMotion.configure(dialog, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, 0);
        if (page.showDetailWindow(dialog)) actions.get(0).requestFocus();
    }
}
