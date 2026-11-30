package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class VideoHomeLayoutTest {
    @Test public void threeCardsFitAndKeepReferenceProportions() {
        for (int[] screen : new int[][]{{1920, 1080}, {1280, 720}, {960, 540}}) {
            float density=screen[0]/1280f;
            int width=screen[0]-Math.round(112*density);
            VideoHomeLayout layout=new VideoHomeLayout(screen[0],width,Math.round(300*density),density,3);
            assertTrue(layout.inset*2+layout.cardWidth*3+layout.gap*2<=width);
            assertEquals(0.425,layout.cardHeight/(double)layout.cardWidth,0.01);
            assertTrue(layout.cardHeight<=Math.round(240*density));
        }
    }

    @Test public void shortAndNarrowSpacesNeverOverflow() {
        VideoHomeLayout layout=new VideoHomeLayout(720,600,120,1f,3);
        assertTrue(layout.inset*2+layout.cardWidth*3+layout.gap*2<=600);
        assertTrue(layout.cardHeight<=60);
        assertTrue(layout.cardWidth>0&&layout.cardHeight>0);
    }
}
