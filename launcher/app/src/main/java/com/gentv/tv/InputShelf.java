package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.HorizontalGridView;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Bottom-aligned input picker. The caller owns scanning and executing source routes. */
final class InputShelf {
    private static final int WHITE = Color.WHITE;
    private static final int INK = 0xFF202832;
    private static final int MUTED = 0xFFB6BDC6;
    private static final int SECONDARY = 0xFFD3D8DF;
    private static final int CARD_HEIGHT = 128;
    private static final float FOCUSED_SCALE = 1.04f;

    final TvPopupWindow window;
    final boolean preview;
    private final Context context;
    private final boolean connectedOnly;
    private final float unit;
    private final int cardWidth;
    private final int shadow;
    private final LinearLayout surface;
    private HorizontalGridView grid;
    private Cards adapter;
    private TextView connected;
    private InputShelfSnapshot snapshot;
    private boolean expanded;
    private String lastFocusedId;

    InputShelf(View home, boolean connectedOnly, boolean preview) {
        context = home.getContext();
        this.connectedOnly = connectedOnly;
        this.preview = preview;
        // Scale the approved 16:9 proportions to the active home window (including 720p).
        unit = Math.min(home.getWidth() / 1344f, home.getHeight() / 756f);
        int width = home.getWidth() - px(112);
        shadow = px(10);
        cardWidth = (width - px(52) - 4 * px(20)) / 5;

        FrameLayout frame = new FrameLayout(context);
        frame.setClipChildren(false);
        frame.setClipToPadding(false);
        frame.setBackground(new RoundedSurface(px(28), Color.TRANSPARENT, shadow, shadow, 0x40000000));

        surface = column();
        surface.setBackground(QuickSettingsGlass.panelSurface(context, R.dimen.glass_panel_corner_radius));
        showCards(surface);
        FrameLayout.LayoutParams panel = new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        panel.setMargins(shadow, shadow, shadow, shadow);
        frame.addView(surface, panel);
        window = new TvPopupWindow(frame, width + 2 * shadow, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setOutsideTouchable(true);
    }

    void show(View home) {
        window.prepareGlass(surface, home, R.dimen.glass_panel_corner_radius);
        window.showAtLocation(home, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, px(35) - shadow);
        grid.requestFocus();
    }

    void update(InputShelfSnapshot next) {
        snapshot = next;
        render(null);
    }

    private void render(String expandTo) {
        List<InputShelfSnapshot.Card> cards = snapshot.visibleCards(connectedOnly && !expanded,
                context.getString(R.string.more_inputs));
        rememberFocus();
        int selected = InputShelfSnapshot.focusedPosition(adapter.items, cards,
                expandTo == null ? lastFocusedId : expandTo);
        lastFocusedId = cards.get(selected).id;
        int before = grid.getSelectedPosition();
        adapter.submit(cards);
        if (expandTo != null) {
            focusExpandedCard(expandTo);
        } else if (before != selected) {
            grid.setSelectedPosition(selected);
        }

        int count = snapshot.connectedCount();
        connected.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        if (count > 0) {
            connected.setText(context.getResources().getQuantityString(R.plurals.input_shelf_connected, count, count));
        }
    }

    private void focusExpandedCard(String id) {
        // Leanback snaps if an adapter update still needs layout. Start the smooth scroll once it has landed.
        grid.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                grid.getViewTreeObserver().removeOnPreDrawListener(this);
                if (window.isShowing()) {
                    int position = InputShelfSnapshot.focusedPosition(adapter.items, adapter.items, id);
                    if (position >= 0) grid.setSelectedPositionSmooth(position);
                }
                return true;
            }
        });
    }

    private void rememberFocus() {
        int selected = grid.getSelectedPosition();
        if (selected >= 0 && selected < adapter.items.size()) lastFocusedId = adapter.items.get(selected).id;
    }

    private void showCards(LinearLayout surface) {
        surface.setPadding(0, px(19), 0, px(8));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(px(27), 0, px(27), 0);
        surface.addView(header, new LinearLayout.LayoutParams(-1, px(33)));
        header.addView(text(context.getString(R.string.inputs), 23, WHITE, true));
        connected = text(null, 15, SECONDARY, false);
        connected.setPadding(px(10), px(4), px(10), px(4));
        connected.setBackground(rounded(px(9), 0x25FFFFFF, 0));
        LinearLayout.LayoutParams badge = new LinearLayout.LayoutParams(-2, -2);
        badge.setMarginStart(px(13));
        header.addView(connected, badge);
        header.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        header.addView(text(context.getString(R.string.input_shelf_controls), 16, MUTED, false));

        // The viewport clips the scrolling strip, so leave room above and below the scaled card and its glow.
        int rowHeight = px(CARD_HEIGHT);
        int focusPadding = px(20);
        FrameLayout viewport = new FrameLayout(context);
        surface.addView(viewport, new LinearLayout.LayoutParams(-1, rowHeight + 2 * focusPadding));
        grid = new HorizontalGridView(context);
        grid.setNumRows(1);
        grid.setRowHeight(rowHeight);
        grid.setHorizontalSpacing(px(20));
        // Leanback's default focus scroll strategy aligns the card using these offsets.
        grid.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        grid.setWindowAlignmentOffsetPercent(50f);
        grid.setItemAlignmentOffsetPercent(50f);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setPadding(px(26), focusPadding, px(26), focusPadding);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setItemAnimator(null);
        grid.setHasFixedSize(true);
        adapter = new Cards();
        grid.setAdapter(adapter);
        grid.setOnKeyInterceptListener(event -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            int key = event.getKeyCode();
            int selected = grid.getSelectedPosition();
            boolean rtl = grid.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            int first = rtl ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
            int last = rtl ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
            if (FocusBoundaryMotion.yDp(key) != 0f || key == first && selected == 0
                    || key == last && selected == adapter.getItemCount() - 1) FocusBoundaryMotion.atBoundary();
            return false;
        });
        viewport.addView(grid, new FrameLayout.LayoutParams(-1, -1));
    }

    private void activate(InputShelfSnapshot.Card card) {
        if (InputShelfSnapshot.MORE_ID.equals(card.id)) {
            expanded = true;
            render(snapshot.firstFoldedId());
        } else {
            window.dismiss();
            if (card.action != null) card.action.run();
        }
    }

    private int px(float value) {
        return Math.round(unit * value);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        return column;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(context);
        text.setIncludeFontPadding(false);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        text.setText(value);
        return text;
    }

    private ImageView icon(int drawable, int color) {
        ImageView icon = new ImageView(context);
        icon.setImageDrawable(CompatApi.drawable(context, drawable));
        icon.setColorFilter(color);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return icon;
    }

    private GradientDrawable rounded(int radius, int fill, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(radius);
        shape.setColor(fill);
        if (stroke != 0) shape.setStroke(Math.max(1, px(1)), stroke);
        return shape;
    }

    private final class Cards extends RecyclerView.Adapter<CardView> {
        private final Map<String, Long> stableIds = new HashMap<>();
        private List<InputShelfSnapshot.Card> items = Collections.emptyList();

        Cards() { setHasStableIds(true); }

        void submit(List<InputShelfSnapshot.Card> next) {
            List<InputShelfSnapshot.Card> old = items;
            for (InputShelfSnapshot.Card card : next) {
                if (!stableIds.containsKey(card.id)) stableIds.put(card.id, (long) stableIds.size());
            }
            items = next;
            DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return old.size(); }
                @Override public int getNewListSize() { return next.size(); }
                @Override public boolean areItemsTheSame(int from, int to) {
                    return old.get(from).id.equals(next.get(to).id);
                }
                @Override public boolean areContentsTheSame(int from, int to) {
                    return old.get(from).sameAppearance(next.get(to));
                }
            }).dispatchUpdatesTo(this);
        }

        @Override public int getItemCount() { return items.size(); }
        @Override public long getItemId(int position) { return stableIds.get(items.get(position).id); }

        @NonNull @Override public CardView onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            CardView holder = new CardView();
            holder.itemView.setOnClickListener(v -> {
                int position = holder.getBindingAdapterPosition();
                if (position != RecyclerView.NO_POSITION) activate(items.get(position));
            });
            return holder;
        }

        @Override public void onBindViewHolder(@NonNull CardView holder, int position) {
            holder.bind(items.get(position));
        }
    }

    private final class CardView extends RecyclerView.ViewHolder {
        private final LinearLayout body;
        private final ImageView icon;
        private final TextView title, subtitle, status;
        private final View dot;
        private final GradientDrawable focused = new RoundedSurface(px(17), WHITE, 0, px(13), 0x65D4E6FF);
        private final GradientDrawable slate = rounded(px(17), 0x38A4B2C5, 0x42D9E2F0);
        private final GradientDrawable subdued = rounded(px(17), 0x2294A3B6, 0x25D9E2F0);
        private InputShelfSnapshot.State state;

        CardView() {
            super(column());
            body = (LinearLayout) itemView;
            // Plain params make RecyclerView ask Leanback to generate its own LayoutParams subclass.
            body.setLayoutParams(new ViewGroup.LayoutParams(cardWidth, px(CARD_HEIGHT)));
            body.setPadding(px(16), px(17), px(16), px(16));
            body.setFocusable(true);
            body.setOnFocusChangeListener((v, hasFocus) -> style(hasFocus, true));

            LinearLayout top = new LinearLayout(context);
            top.setGravity(Gravity.CENTER_VERTICAL);
            body.addView(top, new LinearLayout.LayoutParams(-1, px(31)));
            icon = icon(R.drawable.ic_input, MUTED);
            top.addView(icon, new LinearLayout.LayoutParams(px(32), px(32)));
            top.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
            dot = new View(context);
            LinearLayout.LayoutParams dotSize = new LinearLayout.LayoutParams(px(9), px(9));
            dotSize.setMarginEnd(px(7));
            top.addView(dot, dotSize);
            status = text(null, 15, MUTED, false);
            top.addView(status);

            body.addView(new View(context), new LinearLayout.LayoutParams(1, 0, 1));
            title = text(null, 19, WHITE, true);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            body.addView(title, new LinearLayout.LayoutParams(-1, -2));
            subtitle = text(null, 15, SECONDARY, false);
            subtitle.setSingleLine();
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams subtitleSize = new LinearLayout.LayoutParams(-1, -2);
            subtitleSize.topMargin = px(3);
            body.addView(subtitle, subtitleSize);
        }

        void bind(InputShelfSnapshot.Card card) {
            state = card.state;
            int iconRes;
            switch (card.kind) {
                case HDMI: iconRes = R.drawable.ic_input; break;
                case AV: iconRes = R.drawable.ic_av; break;
                case TV: iconRes = R.drawable.ic_livetv; break;
                default: iconRes = R.drawable.ic_qs_input;
            }
            icon.setImageDrawable(CompatApi.drawable(context, iconRes));
            title.setText(card.title);
            subtitle.setText(card.subtitle);
            subtitle.setVisibility(card.subtitle == null ? View.GONE : View.VISIBLE);
            style(body.hasFocus(), false);
        }

        private void style(boolean hasFocus, boolean animate) {
            if (state == null) return;
            boolean disconnected = state == InputShelfSnapshot.State.DISCONNECTED;
            body.setBackground(hasFocus ? focused : disconnected ? subdued : slate);
            title.setTextColor(hasFocus ? INK : disconnected ? MUTED : WHITE);
            subtitle.setTextColor(hasFocus ? 0xFF515A65 : SECONDARY);
            icon.setColorFilter(hasFocus ? INK : disconnected ? 0xFF929CA8 : SECONDARY);
            int statusColor = hasFocus ? 0xFF535D68 : 0xFFACB6C2;
            dot.setVisibility(View.GONE);
            status.setVisibility(state == InputShelfSnapshot.State.NONE ? View.GONE : View.VISIBLE);
            if (state == InputShelfSnapshot.State.CONNECTED) {
                status.setText(R.string.connected);
                statusColor = hasFocus ? 0xFF16734B : 0xFF7CDFAB;
                dot.setBackground(rounded(px(5), 0xFF46BE7F, 0));
                dot.setVisibility(View.VISIBLE);
            } else if (state == InputShelfSnapshot.State.STANDBY) {
                status.setText(R.string.standby);
                statusColor = hasFocus ? 0xFF8A500C : 0xFFFFC267;
                dot.setBackground(rounded(px(5), 0xFFEBA63E, 0));
                dot.setVisibility(View.VISIBLE);
            } else if (disconnected) {
                status.setText(R.string.input_shelf_disconnected);
            }
            status.setTextColor(statusColor);

            float scale = hasFocus ? FOCUSED_SCALE : 1f;
            body.animate().cancel();
            if (animate && CompatApi.animatorsEnabled()) {
                body.animate().scaleX(scale).scaleY(scale).setDuration(150).start();
            } else {
                body.setScaleX(scale);
                body.setScaleY(scale);
            }
        }
    }

    /** Soft shadow for the panel and light spill for focused controls, including Android 4.2. */
    private static final class RoundedSurface extends GradientDrawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF spread = new RectF();
        private final int radius, inset, reach, shade;

        RoundedSurface(int radius, int fill, int inset, int reach, int shade) {
            this.radius = radius;
            this.inset = inset;
            this.reach = reach;
            this.shade = shade;
            setColor(fill);
            setCornerRadius(radius);
        }

        @Override public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            for (int layer = 6; layer > 0; layer--) {
                float padding = reach * layer / 6f - inset;
                spread.set(bounds.left - padding, bounds.top - padding,
                        bounds.right + padding, bounds.bottom + padding);
                paint.setColor((shade & 0x00FFFFFF) | (Color.alpha(shade) / (layer + 2) << 24));
                float round = radius + Math.max(0f, padding);
                canvas.drawRoundRect(spread, round, round, paint);
            }
            super.draw(canvas);
        }
    }
}
