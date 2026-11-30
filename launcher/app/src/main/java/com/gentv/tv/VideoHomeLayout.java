package com.gentv.tv;

/** Geometry of the three desktop shortcuts, calculated from the space the host actually provides. */
final class VideoHomeLayout {
    final int inset, gap, cardWidth, cardHeight;

    VideoHomeLayout(int screenWidth, int contentWidth, int availableHeight, float density, int count) {
        int outer = Math.round(screenWidth * 0.055f);
        inset = Math.max(0, Math.min(contentWidth / 8, outer - Math.round(56 * density)));
        int inner = Math.max(1, contentWidth - inset * 2);
        gap = Math.max(1, Math.min(Math.round(18 * density), inner / 20));
        int columns = Math.max(1, Math.min(3, count));
        cardWidth = Math.max(1, (inner - gap * (columns - 1)) / columns);
        // Reference cards are approximately 2.35:1. The title and focus ring also need room on short screens.
        cardHeight = Math.max(1, Math.min(Math.round(cardWidth * 0.425f),
                Math.max(1, availableHeight - Math.round(60 * density))));
    }
}
