package com.gentv.tv;

/** Geometry shared by Tivplay's library cards and its empty-library shortcuts. */
final class VideoHomeLayout {
    final int inset;
    final int gap;
    final int cardWidth;
    final int cardHeight;

    VideoHomeLayout(int screenWidth, int contentWidth, int availableHeight, float density, int count) {
        int outer = Math.round(screenWidth * 0.055f);
        inset = Math.max(0, Math.min(contentWidth / 8, outer - Math.round(56 * density)));
        int inner = Math.max(1, contentWidth - inset * 2);
        gap = Math.max(1, Math.min(Math.round(18 * density), inner / 20));
        int columns = Math.max(1, Math.min(3, count));
        cardWidth = Math.max(1, (inner - gap * (columns - 1)) / columns);
        // The 2.35:1 cards give up height first when the heading and focus ring need room.
        cardHeight = Math.max(1, Math.min(Math.round(cardWidth * 0.425f),
                availableHeight - Math.round(60 * density)));
    }
}
