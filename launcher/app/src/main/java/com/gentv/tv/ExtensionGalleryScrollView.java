package com.gentv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;

/** Centers the focused extension card while keeping the header's normal scroll behavior. */
public final class ExtensionGalleryScrollView extends ScrollView {
    private final Rect cardBounds = new Rect();
    private final Runnable centerCard = this::centerFocusedCard;
    private View focusedCard;
    private boolean animate;
    private ValueAnimator scrollAnimation;

    public ExtensionGalleryScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setAnimateFocusScroll(boolean animate) {
        this.animate = animate;
    }

    @Override public void requestChildFocus(View child, View focused) {
        Object tag = focused.getTag();
        focusedCard = tag instanceof String && ((String) tag).startsWith("card:") ? focused : null;
        cancelCentering();
        super.requestChildFocus(child, focused);
        if (focusedCard != null) postOnAnimation(centerCard);
    }

    @Override public void clearChildFocus(View child) {
        focusedCard = null;
        cancelCentering();
        super.clearChildFocus(child);
    }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        // A card has its own anchor, so ScrollView must not first snap it to the nearest edge.
        return focusedCard == null ? super.computeScrollDeltaToGetChildRectOnScreen(rect) : 0;
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (focusedCard != null) {
            removeCallbacks(centerCard);
            postOnAnimation(centerCard);
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) cancelCentering();
        return super.onInterceptTouchEvent(event);
    }

    @Override protected void onDetachedFromWindow() {
        cancelCentering();
        super.onDetachedFromWindow();
    }

    private void centerFocusedCard() {
        View card = focusedCard;
        if (card == null || card != findFocus() || card.getHeight() == 0 || getHeight() == 0) return;
        card.getDrawingRect(cardBounds);
        offsetDescendantRectToMyCoords(card, cardBounds);
        int target = Math.max(0, Math.min(cardBounds.centerY() - getHeight() / 2,
                getChildAt(0).getHeight() - getHeight()));
        if (target == getScrollY()) return;
        if (!animate) {
            scrollTo(0, target);
            return;
        }
        if (scrollAnimation != null) scrollAnimation.cancel();
        scrollAnimation = ValueAnimator.ofInt(getScrollY(), target);
        scrollAnimation.setDuration(180);
        scrollAnimation.setInterpolator(CompatApi.easeOut());
        scrollAnimation.addUpdateListener(value -> scrollTo(0, (int) value.getAnimatedValue()));
        scrollAnimation.start();
    }

    private void cancelCentering() {
        removeCallbacks(centerCard);
        if (scrollAnimation != null) {
            scrollAnimation.cancel();
            scrollAnimation = null;
        }
    }
}
