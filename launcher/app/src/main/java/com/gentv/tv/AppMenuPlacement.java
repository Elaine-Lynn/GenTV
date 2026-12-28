package com.gentv.tv;

/** Placement in window-local pixels, using the already enlarged spotlight bounds. */
final class AppMenuPlacement {
    static final class Bounds {
        final int left, top, right, bottom;

        Bounds(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    final int left, top, height;
    final boolean anchored;

    private AppMenuPlacement(int left, int top, int height, boolean anchored) {
        this.left = left;
        this.top = top;
        this.height = height;
        this.anchored = anchored;
    }

    static AppMenuPlacement locate(int width, int height, int menuWidth, int menuHeight,
                                   int margin, int gap, int minHeight, Bounds anchor, int cardCenterY) {
        int lastLeft = width - margin - menuWidth;
        int lastTop = height - margin - menuHeight;
        if (anchor != null && anchor.right > 0 && anchor.left < width
                && anchor.bottom > 0 && anchor.top < height) {
            int top = clamp(cardCenterY - menuHeight / 2, margin, lastTop);
            int rightSide = anchor.right + gap;
            if (rightSide <= lastLeft) return new AppMenuPlacement(Math.max(margin, rightSide), top, menuHeight, true);
            int leftSide = anchor.left - gap - menuWidth;
            if (leftSide >= margin) return new AppMenuPlacement(Math.min(lastLeft, leftSide), top, menuHeight, true);

            // A narrow window can run out of room on both sides. Use the larger vertical space.
            int below = anchor.bottom + gap;
            int above = anchor.top - gap;
            int bottomRoom = height - margin - below;
            int topRoom = above - margin;
            int room = Math.max(bottomRoom, topRoom);
            if (room >= Math.min(menuHeight, minHeight)) {
                int left = clamp(anchor.left + (anchor.right - anchor.left - menuWidth) / 2, margin, lastLeft);
                int fittedHeight = Math.min(menuHeight, room);
                return new AppMenuPlacement(left, bottomRoom >= topRoom ? below : above - fittedHeight,
                        fittedHeight, true);
            }
        }
        return new AppMenuPlacement((width - menuWidth) / 2, (height - menuHeight) / 2, menuHeight, false);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}
