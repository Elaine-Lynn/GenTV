package com.gentv.tv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class UiFontTest {
    @Test
    public void fallbackKeepsTheWeightOfTheBundledFont() {
        assertEquals("sans-serif-medium", UiFont.fallbackFamily("res/font/outfit_medium.xml"));
        assertEquals("sans-serif-light", UiFont.fallbackFamily("res/font/outfit_light.xml"));
        assertEquals("sans-serif-thin", UiFont.fallbackFamily("res/font/outfit_extralight.xml"));
        assertEquals("sans-serif", UiFont.fallbackFamily("res/font/outfit_regular.xml"));
        assertEquals("sans-serif", UiFont.fallbackFamily("res/font/outfit.ttf"));
    }
}
