package com.gentv.tv;

import android.content.Intent;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LegacyXiaomiInputsTest {
    @Test public void api19TvUsesTheExplicitPlayerAndLegacySourceNumbers() {
        boolean available = LegacyXiaomiInputs.available(19, LegacyXiaomiInputsTest::xiaomiTv, () -> true);
        List<LegacyXiaomiInputs.Source> sources = LegacyXiaomiInputs.menu(available, port -> null, () -> false);
        assertEquals(Arrays.asList(23, 24, 25, 2, 1), sourceNumbers(sources));
        assertEquals(Arrays.asList("HDMI 1", "HDMI 2", "HDMI 3", "AV", null),
                sources.stream().map(source -> source.label).collect(Collectors.toList()));
        assertEquals(R.string.source_analog_tv, sources.get(4).labelRes);
        for (LegacyXiaomiInputs.Source source : sources) {
            assertEquals("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY", source.action);
            assertEquals("com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.ExternalSourceActivity", source.component);
        }
        assertEquals("input", LegacyXiaomiInputs.INPUT_EXTRA);
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP, LegacyXiaomiInputs.FLAGS);
    }

    @Test public void validHdmiOrderOverridesDefaultsAndInvalidValuesFallBack() {
        List<LegacyXiaomiInputs.Source> sources = LegacyXiaomiInputs.menu(true, port ->
                LegacyXiaomiInputs.firstValidHdmiOrder("hdmi" + port + "_order", key -> {
                    if ("hdmi1_order".equals(key)) return " 24 ";
                    if ("hdmi2_order".equals(key)) return "23";
                    return "2";
                }), () -> false);
        assertEquals(Arrays.asList(24, 23, 25, 2, 1), sourceNumbers(sources));
    }

    @Test public void firstValidHdmiOrderSkipsMissingInvalidAndUnreadableSettings() {
        assertEquals(Integer.valueOf(24), LegacyXiaomiInputs.firstValidHdmiOrder("hdmi1_order",
                key -> null, key -> "1", key -> { throw new SecurityException(); }, key -> "24"));
        assertEquals(Integer.valueOf(23), LegacyXiaomiInputs.firstValidHdmiOrder("hdmi1_order",
                key -> "23", key -> { throw new AssertionError("Should stop at the first valid number"); }));
        assertNull(LegacyXiaomiInputs.firstValidHdmiOrder("hdmi1_order", key -> "26"));
    }

    @Test public void boxMarkersOverrideTheTvBrandAndBuildTraits() {
        assertFalse(LegacyXiaomiInputs.isTelevision("Xiaomi", "Xiaomi", "MiBOX3", "oneday", "oneday", "tv"));
        assertFalse(LegacyXiaomiInputs.isTelevision("Xiaomi", "Xiaomi", "Mi TV 2", "vendor", "xiaomi_box", "tv"));
        assertFalse(LegacyXiaomiInputs.isTelevision("Xiaomi", "Xiaomi", "MiTV2", "vendor", "vendor", "tv,stb"));
        assertFalse(LegacyXiaomiInputs.isTelevision("Xiaomi", "Xiaomi", "MiTV2", "vendor", "vendor", "mbx"));
        assertFalse(LegacyXiaomiInputs.available(19, () -> false, () -> {
            throw new AssertionError("Boxes must not probe the player");
        }));
    }

    @Test public void requiresATvIdentity() {
        assertFalse(LegacyXiaomiInputs.isTelevision("Other", "Other", "Player", "vendor", "vendor", "tv"));
        assertFalse(LegacyXiaomiInputs.isTelevision("Xiaomi", "Xiaomi", "Phone", "vendor", "vendor", "default"));
        assertTrue(LegacyXiaomiInputs.isTelevision("Xiaomi", "Xiaomi", "L40", "vendor", "vendor", "tv"));
    }

    @Test public void unavailableExternalPlayerLeavesNoMenuAndSkipsPortAndDtmbReads() {
        boolean available = LegacyXiaomiInputs.available(19, LegacyXiaomiInputsTest::xiaomiTv, () -> false);
        assertTrue(LegacyXiaomiInputs.menu(available, port -> {
            throw new AssertionError("No player for this port");
        }, () -> { throw new AssertionError("No source menu for DTMB"); }).isEmpty());
    }

    @Test public void digitalTvRequiresItsOwnCallableActivity() {
        assertEquals(5, LegacyXiaomiInputs.menu(true, port -> null, () -> false).size());
        List<LegacyXiaomiInputs.Source> sources = LegacyXiaomiInputs.menu(true, port -> null, () -> true);
        assertEquals(6, sources.size());
        LegacyXiaomiInputs.Source dtmb = sources.get(5);
        assertEquals(R.string.source_digital_tv, dtmb.labelRes);
        assertEquals("com.xiaomi.mitv.tvplayer.DTMB_PLAY", dtmb.action);
        assertEquals("com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.dtmb.DTMBActivity", dtmb.component);
        assertNull(dtmb.input);
    }

    @Test public void legacyProbeRunsOnlyOnApi17Through20() {
        assertTrue(LegacyXiaomiInputs.available(17, LegacyXiaomiInputsTest::xiaomiTv, () -> true));
        assertTrue(LegacyXiaomiInputs.available(20, LegacyXiaomiInputsTest::xiaomiTv, () -> true));
        for (int sdk : new int[]{16, 21, 34}) {
            assertFalse(LegacyXiaomiInputs.available(sdk,
                    () -> { throw new AssertionError("TV identity should be skipped"); },
                    () -> { throw new AssertionError("Player should be skipped"); }));
        }
    }

    private static boolean xiaomiTv() {
        return LegacyXiaomiInputs.isTelevision("Xiaomi", "Xiaomi", "MiTV2-40", "vendor", "vendor", "default");
    }

    private static List<Integer> sourceNumbers(List<LegacyXiaomiInputs.Source> sources) {
        return sources.stream().map(source -> source.input).collect(Collectors.toList());
    }
}
