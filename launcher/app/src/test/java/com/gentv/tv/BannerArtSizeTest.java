package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class BannerArtSizeTest {
    @Test public void decodeBudgetIncludesFocusZoomAndRoundsUp() {
        int width = BannerArtSize.width(270, 1.12f * 1.035f * 1.1f);
        assertTrue(width >= Math.ceil(270 * 1.12f * 1.035f * 1.1f));
        assertTrue(width < 270 * 1.12f * 1.035f * 1.1f + 64);
        assertEquals(0, width % 64);
    }

    @Test public void largeSourceIsSubsampledWithoutDecodingBelowTheDisplayBudget() {
        for (int source : new int[]{320, 640, 1920, 3840, 8192}) {
            for (int requested : new int[]{64, 256, 384, 704, 1024}) {
                int target = Math.min(source, requested);
                int sourceHeight = source * 9 / 16;
                int height = BannerArtSize.height(source, sourceHeight, target);
                int sample = BannerArtSize.sample(source, sourceHeight, target, height);
                assertTrue(source / sample >= target);
                assertTrue(sourceHeight / sample >= height);
                assertTrue(source / (sample * 2) < target || sourceHeight / (sample * 2) < height);
                assertEquals(0, sample & (sample - 1));
            }
        }
    }

    @Test public void cacheBudgetIsBoundedAcrossSmallAndLargeHeaps() {
        assertEquals(2 * 1024 * 1024, BannerArtSize.cacheBytes(32L * 1024 * 1024));
        assertEquals(4 * 1024 * 1024, BannerArtSize.cacheBytes(128L * 1024 * 1024));
        assertEquals(8 * 1024 * 1024, BannerArtSize.cacheBytes(1024L * 1024 * 1024));
        assertTrue(BannerArtSize.width(100000, 2f) <= 2048);
        assertTrue(BannerArtSize.width(0, 0) > 0);
    }
}
