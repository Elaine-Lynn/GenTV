package com.gentv.tv;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class SettingsFallbackTest {
    @Test public void immediateBouncesTryEachPageOnlyOnce() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("native", "aosp"), 1000);
        assertEquals("native", fallback.next(1200));
        assertEquals("aosp", fallback.next(1400));
        assertNull(fallback.next(1500));
    }
    @Test public void normalBackDoesNotOpenAnotherPage() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("aosp"), 1000);
        assertNull(fallback.next(1801));
        assertNull(fallback.next(1900));
    }
    @Test public void subsequentBounceUsesTheLastLaunchTime() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("native", "aosp"), 1000);
        assertEquals("native", fallback.next(1700));
        assertEquals("aosp", fallback.next(2400));
    }
    @Test public void clockResetCannotTriggerOldFallbacks() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("aosp"), 1000);
        assertNull(fallback.next(900));
    }
}
