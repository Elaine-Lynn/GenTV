package com.gentv.tv;

import org.junit.Test;

import static org.junit.Assert.*;

public class AppIconsTest {
    @Test public void ordinaryArtworkIsUsedAsItIs() {
        assertNull(AppIcons.reduced(512, 512));
        assertNull(AppIcons.reduced(1920, 1080));
        assertNull(AppIcons.reduced(AppIcons.LIMIT, AppIcons.LIMIT));
    }

    @Test public void artworkWithoutASizeIsLeftAlone() {
        assertNull(AppIcons.reduced(-1, -1));
        assertNull(AppIcons.reduced(0, 9000));
    }

    @Test public void hugeArtworkIsReducedInProportion() {
        assertArrayEquals(new int[]{1024, 1024}, AppIcons.reduced(8000, 8000));
        assertArrayEquals(new int[]{1024, 576}, AppIcons.reduced(3840, 2160));
        assertArrayEquals(new int[]{1024, 1}, AppIcons.reduced(20000, 2));
    }
}
