package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

/** TV single-choice and action lists share the same bounded, D-pad scrollable sheet. */
final class GlassOptionsDialog {
    interface Pick { void select(int position); }
    private static final int NONE = -1;

    private GlassOptionsDialog() { }

    static Dialog create(Activity host, CharSequence title, String[] choices, Pick selected) {
        return create(host, title, choices, NONE, selected);
    }

    static Dialog create(Activity host, CharSequence title, String[] choices, int checked, Pick selected) {
        return build(host, title, choices, checked, true, NONE, selected);
    }

    static Dialog actions(Activity host, CharSequence title, String[] choices, int destructive, Pick selected) {
        return build(host, title, choices, NONE, false, destructive, selected);
    }

    static int initialPosition(int checked, int size) {
        return size == 0 ? NONE : checked >= 0 && checked < size ? checked : 0;
    }

    private static Dialog build(Activity host, CharSequence title, String[] choices, int checked,
                                boolean radio, int destructive, Pick selected) {
        TvDialog dialog = new TvDialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        QuickSettingsGlass.pad(card);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        TextView heading = new TextView(host);
        heading.setText(title);
        heading.setTextSize(20);
        heading.setIncludeFontPadding(false);
        heading.setTextColor(QuickSettingsGlass.WHITE);
        heading.setTypeface(UiFont.get(host, R.string.font_medium));
        card.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        VerticalGridView list = new VerticalGridView(host);
        list.setNumColumns(1);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setPadding(dp(host, 5), dp(host, 4), dp(host, 5), dp(host, 4));
        int gap = QuickSettingsGlass.size(host, R.dimen.glass_item_gap);
        list.setVerticalSpacing(gap);
        list.setItemAnimator(null);
        boolean motion = QuickSettingsGlass.motion(host);
        int available = Math.max(dp(host, 80), host.getResources().getDisplayMetrics().heightPixels - dp(host, 170));
        int rowHeight = QuickSettingsGlass.size(host, R.dimen.glass_row_height);
        int fullHeight = rowHeight * choices.length + gap * Math.max(0, choices.length - 1)
                + list.getPaddingTop() + list.getPaddingBottom();
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Math.min(available, fullHeight));
        params.topMargin = dp(host, 2);
        card.addView(list, params);
        list.setAdapter(new RecyclerView.Adapter<Holder>() {
            @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                return new Holder(host, radio, type == 1, motion);
            }

            @Override public int getItemViewType(int position) { return position == destructive ? 1 : 0; }

            @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
                holder.label.setText(choices[position]);
                holder.row.setContentDescription(choices[position]);
                holder.row.setSelected(position == checked);
                if (holder.mark != null) holder.mark.setOn(position == checked);
                holder.row.setOnClickListener(v -> {
                    dialog.dismiss();
                    selected.select(position);
                });
            }

            @Override public int getItemCount() { return choices.length; }
        });
        dialog.setGlassContent(card);
        DialogMotion.configure(dialog,
                Math.min(dp(host, 460), host.getResources().getDisplayMetrics().widthPixels - dp(host, 48)), -2, .58f);
        dialog.setOnShowListener(ignored -> {
            int initial = initialPosition(checked, choices.length);
            if (initial != NONE) {
                list.setSelectedPosition(initial);
                list.requestFocus();
            }
        });
        return dialog;
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final LinearLayout row;
        final TextView label;
        final QuickSettingsGlass.SelectionMark mark;

        Holder(Activity host, boolean radio, boolean destructive, boolean motion) {
            super(new LinearLayout(host));
            row = (LinearLayout) itemView;
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            row.setMinimumHeight(QuickSettingsGlass.size(host, R.dimen.glass_row_height));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(host, 14), dp(host, 6), dp(host, 14), dp(host, 6));
            row.setFocusable(true);
            row.setClickable(true);
            label = new TextView(host);
            label.setTextSize(16);
            label.setTypeface(UiFont.get(host, R.string.font_regular));
            label.setTextColor(QuickSettingsGlass.ink(destructive));
            label.setDuplicateParentStateEnabled(true);
            label.setMaxLines(2);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
            mark = radio ? new QuickSettingsGlass.SelectionMark(host) : null;
            if (mark != null) {
                int size = dp(host, 20);
                LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(size, size);
                markParams.setMarginStart(dp(host, 12));
                row.addView(mark, markParams);
                row.setOnFocusChangeListener((v, focused) -> mark.setInverted(focused));
            }
            QuickSettingsGlass.row(row, destructive, false, motion);
        }
    }

    private static int dp(Activity host, int size) { return QuickSettingsGlass.dp(host, size); }
}
