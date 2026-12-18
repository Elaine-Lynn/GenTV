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

    @Test public void guardedNetworkReturnMayUseTheExact2500MsBoundary() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("native", "aosp"), 1000, true);
        fallback.stockHomeSeen(3499);
        assertTrue(fallback.returningFromStockHome(3500));
        assertEquals("native", fallback.next(3500));
        assertFalse(fallback.returningFromStockHome(3501));
        assertNull(fallback.next(4301));
    }

    @Test public void networkReturnAfter2500MsStillExpires() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("native"), 1000, true);
        fallback.stockHomeSeen(1900);
        assertNull(fallback.next(3501));
    }

    @Test public void networkNeedsNewStockHomeEvidenceForEachLaunch() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("native", "aosp"), 1000, true);
        fallback.stockHomeSeen(999);
        assertFalse(fallback.returningFromStockHome(1801));
        fallback.stockHomeSeen(1700);
        assertEquals("native", fallback.next(1900));
        fallback.launched(1950);
        fallback.stockHomeSeen(1920);
        assertNull(fallback.next(2800));
    }

    @Test public void stockHomeEvidenceDoesNotExtendOtherSettings() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("aosp"), 1000);
        fallback.stockHomeSeen(1801);
        assertNull(fallback.next(1900));
    }

    @Test public void ordinaryNetworkBackStillExpires() {
        SettingsFallback<String> fallback = new SettingsFallback<>(Arrays.asList("aosp"), 1000, true);
        assertNull(fallback.next(1801));
    }
}
