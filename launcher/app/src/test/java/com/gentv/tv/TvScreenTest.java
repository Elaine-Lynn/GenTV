package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class TvScreenTest {
    @Test public void normalTvResolutionsUseTheSameLogicalCanvas() {
        for (int[] size : new int[][]{{1280, 720}, {1920, 1080}, {2560, 1440}, {3840, 2160}}) {
            assertTrue(TvScreen.baseOnWidth(size[0], size[1]));
            float density = size[0] / (float) TvScreen.DESIGN_WIDTH;
            assertEquals(720f, size[1] / density, 0.01f);
            assertEquals(428f / 1280f, 428f * density / size[0], 0.0001f);
        }
    }

    @Test public void ultrawideUsesHeightAndLeavesHorizontalRoom() {
        assertFalse(TvScreen.baseOnWidth(2560, 1080));
        assertFalse(TvScreen.baseOnWidth(3440, 1440));
    }

    @Test public void narrowerScreensUseWidthAndLeaveVerticalRoom() {
        assertTrue(TvScreen.baseOnWidth(1024, 768));
        assertTrue(TvScreen.baseOnWidth(1280, 800));
    }

    @Test public void designFitsBothAxesWithoutDistortion() {
        for (int[] size : new int[][]{{1280, 720}, {1920, 1080}, {3840, 2160}, {2560, 1080}, {1024, 768}}) {
            boolean width = TvScreen.baseOnWidth(size[0], size[1]);
            float scale = width ? size[0] / (float) TvScreen.DESIGN_WIDTH
                    : size[1] / (float) TvScreen.DESIGN_HEIGHT;
            assertTrue(TvScreen.DESIGN_WIDTH * scale <= size[0] + 0.01f);
            assertTrue(TvScreen.DESIGN_HEIGHT * scale <= size[1] + 0.01f);
        }
    }

    @Test public void missingDisplaySizeDoesNotSelectAnInvalidHeight() {
        assertTrue(TvScreen.baseOnWidth(0, 0));
        assertTrue(TvScreen.baseOnWidth(1920, 0));
        assertTrue(TvScreen.baseOnWidth(-1, 1080));
    }
}
