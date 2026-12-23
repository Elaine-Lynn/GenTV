package com.gentv.tv;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class DeclaredHomesTest {
    @Test public void manifestNamesBecomeFullClassNames() {
        assertEquals("app.orchard.tv.MainActivity", DeclaredHomes.className("app.orchard.tv", ".MainActivity"));
        assertEquals("app.orchard.tv.MainActivity", DeclaredHomes.className("app.orchard.tv", "MainActivity"));
        assertEquals("app.orchard.tv.MainActivity", DeclaredHomes.className("app.halotv.launcher", "app.orchard.tv.MainActivity"));
    }
}
