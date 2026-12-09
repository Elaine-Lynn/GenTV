package com.gentv.tv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class UiFontTest {
    @Test
    public void fallbackKeepsTheWeightOfTheBundledFont() {
        assertEquals("sans-serif-medium", UiFont.fallbackFamily(R.string.font_medium));
        assertEquals("sans-serif-light", UiFont.fallbackFamily(R.string.font_light));
        assertEquals("sans-serif-thin", UiFont.fallbackFamily(R.string.font_extralight));
        assertEquals("sans-serif", UiFont.fallbackFamily(R.string.font_regular));
        assertEquals("sans-serif", UiFont.fallbackFamily(R.string.font_body));
    }
}
