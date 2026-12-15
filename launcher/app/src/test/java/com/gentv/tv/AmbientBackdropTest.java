package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AmbientBackdropTest {
    @Test public void blurKeepsAFlatPictureAndSpreadsALine() {
        int[] flat = new int[12 * 8];
        java.util.Arrays.fill(flat, 0xFF406080);
        AmbientBackdropView.blur(flat, 12, 8, 5);
        for (int pixel : flat) assertEquals(0xFF406080, pixel);

        int[] line = new int[12 * 8];
        java.util.Arrays.fill(line, 0xFF000000);
        for (int y = 0; y < 8; y++) line[y * 12 + 6] = 0xFFFFFFFF;
        AmbientBackdropView.blur(line, 12, 8, 2);
        assertEquals(255 / 5, line[6] & 255);
        assertEquals(255 / 5, line[4] & 255);
        assertEquals(0, line[3] & 255);
    }

    @Test public void aWhitePictureGivesASoftLightAndColourStaysItself() {
        assertTrue((AmbientBackdropView.vivid(0xFFFFFFFF) & 255) <= 96);
        assertEquals(0xFF000000, AmbientBackdropView.vivid(0xFF000000));
        int blue = AmbientBackdropView.vivid(0xFF1040C0);
        assertTrue((blue & 255) > (blue >> 16 & 255) + 100);
    }
}
