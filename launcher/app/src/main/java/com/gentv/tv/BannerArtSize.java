package com.gentv.tv;

/** Pixel budgets for app artwork, including the largest focused size. */
final class BannerArtSize {
    private BannerArtSize() { }

    static int width(int tileWidth, float scale) {
        int wanted = (int) Math.ceil(Math.max(1, tileWidth) * Math.max(1f, scale));
        return Math.min(2048, Math.max(64, ((wanted + 63) / 64) * 64));
    }

    static int height(int sourceWidth, int sourceHeight, int width) {
        return Math.max(1, (int) Math.round((double) sourceHeight * width / Math.max(1, sourceWidth)));
    }

    static int sample(int width, int height, int targetWidth, int targetHeight) {
        int sample = 1;
        while (sample <= (1 << 28) && width / (sample * 2) >= Math.max(1, targetWidth)
                && height / (sample * 2) >= Math.max(1, targetHeight)) sample *= 2;
        return sample;
    }

    static int cacheBytes(long heap) {
        return (int) Math.max(2L * 1024 * 1024, Math.min(8L * 1024 * 1024, heap / 32));
    }
}
