package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import java.util.function.IntUnaryOperator;

/** TV single-choice and action lists share the same bounded, D-pad scrollable sheet. */
final class GlassOptionsDialog {
    interface Pick { void select(int position); }
    static final int WIDTH_DP = 520;
    static final int TITLE_SP = 21;
    static final int LABEL_SP = 16;
    static final int ROW_DP = 50;
    static final int ROW_GAP_DP = 6;
    static final int LIST_INSET_DP = 4;
    static final int LIST_TOP_DP = 16;
    static final int MAX_LIST_HEIGHT_DP = 340;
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

    static int listHeight(int count, int inset, int gap, int cap, IntUnaryOperator measureRow) {
        if (count == 0) return 0;
        int height = 2 * inset;
        for (int i = 0; i < count && height < cap; i++) {
            height += (i == 0 ? 0 : gap) + measureRow.applyAsInt(i);
        }
        return Math.min(cap, height);
    }

    private static Dialog build(Activity host, CharSequence title, String[] choices, int checked,
                                boolean radio, int destructive, Pick selected) {
        Options options = new Options(host, title, radio, destructive, selected);
        options.update(choices, checked, checked);
        return options.dialog;
    }

    /** The app catalog can fill the same list after the dialog has opened. */
    static final class Options {
        final TvDialog dialog;
        private final Activity host;
        private final VerticalGridView list;
        private final RecyclerView.Adapter<Holder> adapter;
        private final int inset, gap, cap, rowWidth;
        private final boolean radio;
        private String[] choices = new String[0];
        private int checked = NONE;

        Options(Activity host, CharSequence title, Pick selected) {
            this(host, title, true, NONE, selected);
        }

        private Options(Activity host, CharSequence title, boolean radio, int destructive, Pick selected) {
            this.host = host;
            this.radio = radio;
            dialog = new TvDialog(host);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout card = new LinearLayout(host);
            card.setOrientation(LinearLayout.VERTICAL);
            int panelInset = dp(host, 22);
            card.setPadding(panelInset, panelInset, panelInset, dp(host, 18));
            card.setClipChildren(false);
            card.setClipToPadding(false);
            TextView heading = new TextView(host);
            heading.setText(title);
            heading.setTextSize(TITLE_SP);
            heading.setTextColor(QuickSettingsGlass.WHITE);
            heading.setTypeface(UiFont.get(host, R.string.font_medium));
            card.addView(heading, new LinearLayout.LayoutParams(-1, -2));
            list = new FocusVerticalGrid(host);
            list.setNumColumns(1);
            inset = dp(host, LIST_INSET_DP);
            list.setPadding(inset, inset, inset, inset);
            gap = dp(host, ROW_GAP_DP);
            list.setVerticalSpacing(gap);
            list.setItemAnimator(null);
            boolean motion = QuickSettingsGlass.motion(host);
            int width = Math.min(dp(host, WIDTH_DP), host.getResources().getDisplayMetrics().widthPixels - dp(host, 48));
            int available = Math.max(dp(host, 60), host.getResources().getDisplayMetrics().heightPixels - dp(host, 170));
            cap = Math.min(available, dp(host, MAX_LIST_HEIGHT_DP));
            rowWidth = View.MeasureSpec.makeMeasureSpec(Math.max(1, width - 2 * (panelInset + inset)),
                    View.MeasureSpec.EXACTLY);
            card.addView(list, new LinearLayout.LayoutParams(-1, 0));
            adapter = new RecyclerView.Adapter<Holder>() {
                @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                    Holder holder = new Holder(host, radio, type == 1, motion);
                    holder.row.setOnClickListener(v -> {
                        int position = holder.getBindingAdapterPosition();
                        if (position == RecyclerView.NO_POSITION) return;
                        dialog.dismiss();
                        selected.select(position);
                    });
                    return holder;
                }

                @Override public int getItemViewType(int position) { return position == destructive ? 1 : 0; }

                @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
                    holder.label.setText(choices[position]);
                    holder.row.setContentDescription(choices[position]);
                    holder.row.setSelected(position == checked);
                    if (holder.mark != null) holder.mark.setOn(position == checked);
                }

                @Override public int getItemCount() { return choices.length; }
            };
            list.setAdapter(adapter);
            dialog.setGlassContent(card);
            DialogMotion.configure(dialog, width, -2, .58f);
            dialog.setOnShowListener(ignored -> {
                if (choices.length > 0) list.requestFocus();
            });
        }

        int selectedPosition() { return list.getSelectedPosition(); }

        void update(String[] nextChoices, int nextChecked, int focused) {
            choices = nextChoices;
            checked = nextChecked;
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) list.getLayoutParams();
            if (choices.length > 0) {
                // A translated label can wrap. Measure with the same padding and mark as the visible rows.
                Holder sample = new Holder(host, radio, false, false);
                params.height = listHeight(choices.length, inset, gap, cap, index -> {
                    sample.label.setText(choices[index]);
                    sample.row.measure(rowWidth, View.MeasureSpec.UNSPECIFIED);
                    return sample.row.getMeasuredHeight();
                });
                params.topMargin = dp(host, LIST_TOP_DP);
            } else {
                params.height = 0;
                params.topMargin = 0;
            }
            list.setLayoutParams(params);
            adapter.notifyDataSetChanged();
            int initial = initialPosition(focused, choices.length);
            if (initial != NONE) {
                list.setSelectedPosition(initial);
                if (dialog.isShowing()) list.requestFocus();
            }
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final LinearLayout row;
        final TextView label;
        final QuickSettingsGlass.SelectionMark mark;

        Holder(Activity host, boolean radio, boolean destructive, boolean motion) {
            super(new LinearLayout(host));
            row = (LinearLayout) itemView;
            // Let RecyclerView ask Leanback to create its grid-specific LayoutParams.
            row.setLayoutParams(new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.setMinimumHeight(dp(host, ROW_DP));
            row.setGravity(Gravity.CENTER_VERTICAL);
            int horizontal = dp(host, 16), vertical = dp(host, 10);
            row.setPadding(horizontal, vertical, horizontal, vertical);
            row.setFocusable(true);
            row.setClickable(true);
            label = new TextView(host);
            label.setTextSize(LABEL_SP);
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
