package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;
import java.util.function.IntConsumer;

/** Glass selection sheet with Leanback navigation for profiles, applications and mapping actions. */
final class GlassOptionsDialog {
    private GlassOptionsDialog() { }
    static Dialog create(Activity host, CharSequence title, String[] choices, IntConsumer selected) {
        float density = host.getResources().getDisplayMetrics().density;
        Dialog dialog = new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(density, 22), dp(density, 22), dp(density, 22), dp(density, 18));
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setBackground(QuickSettingsGlass.dialogSurface(dp(density, 26), Math.max(1, dp(density, 1))));
        TextView heading = new TextView(host);
        heading.setText(title);
        heading.setTextSize(21);
        heading.setTextColor(0xfff5f7fa);
        heading.setTypeface(UiFont.get(host, R.string.font_medium));
        card.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        VerticalGridView list = new VerticalGridView(host);
        list.setNumColumns(1);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setPadding(dp(density, 4), dp(density, 4), dp(density, 4), dp(density, 4));
        list.setVerticalSpacing(dp(density, 6));
        list.setItemAnimator(null);
        int available = Math.max(dp(density, 60), host.getResources().getDisplayMetrics().heightPixels - dp(density, 170));
        int height = Math.min(available, Math.min(dp(density, 340), dp(density, Math.max(1, choices.length) * 56 + 8)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height);
        params.topMargin = dp(density, 16);
        card.addView(list, params);
        list.setAdapter(new RecyclerView.Adapter<Holder>() {
            @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                TextView row = new TextView(host);
                row.setTextSize(16);
                row.setTypeface(UiFont.get(host, R.string.font_regular));
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(density, 16), dp(density, 10), dp(density, 16), dp(density, 10));
                row.setMinHeight(dp(density, 50));
                row.setMaxLines(2);
                row.setFocusable(true);
                row.setClickable(true);
                row.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[]{}},
                        new int[]{0xff111418, 0xfff5f7fa}));
                row.setBackgroundResource(R.drawable.watchdog_row);
                CompatApi.disableDefaultFocusHighlight(row);
                RecyclerView.LayoutParams rowParams = ((RecyclerView) parent).getLayoutManager().generateDefaultLayoutParams();
                rowParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
                rowParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                row.setLayoutParams(rowParams);
                return new Holder(row);
            }
            @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
                holder.label.setText(choices[position]);
                holder.label.setOnClickListener(v -> { dialog.dismiss(); selected.accept(position); });
            }
            @Override public int getItemCount() { return choices.length; }
        });
        dialog.setContentView(card);
        dialog.setOnShowListener(ignored -> {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawableResource(android.R.color.transparent);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(.58f);
                window.setLayout(Math.min(dp(density, 520), host.getResources().getDisplayMetrics().widthPixels - dp(density, 48)), -2);
            }
            list.setSelectedPosition(0);
            list.requestFocus();
        });
        return dialog;
    }
    private static final class Holder extends RecyclerView.ViewHolder {
        final TextView label;
        Holder(TextView label) { super(label); this.label = label; }
    }
    private static int dp(float density, int size) { return Math.round(density * size); }
}
