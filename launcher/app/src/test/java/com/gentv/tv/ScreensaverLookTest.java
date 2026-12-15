package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ScreensaverLookTest {
    @Test public void noStartTimeMeansOffWhateverStyleIsRemembered() {
        assertEquals(ScreensaverLook.OFF, ScreensaverLook.active(0, ScreensaverIdle.STYLE_AERIAL, ""));
        assertEquals(ScreensaverLook.OFF, ScreensaverLook.active(0, ScreensaverIdle.STYLE_FLIP_CLOCK, "glacier"));
    }

    @Test public void everyPictureIsFoundAgainFromWhatItSaves() {
        for (ScreensaverLook look : ScreensaverLook.values()) {
            if (look == ScreensaverLook.OFF) continue;
            assertEquals(look, ScreensaverLook.active(10, look.style, look.clock == null ? "glacier" : look.clock.key));
        }
    }

    @Test public void unknownValuesFallBackToTheDefaults() {
        assertEquals(ScreensaverLook.AERIAL, ScreensaverLook.active(2, "retired", null));
        assertEquals(ScreensaverLook.GRAPHITE, ScreensaverLook.active(2, ScreensaverIdle.STYLE_FLIP_CLOCK, "retired"));
    }

    @Test public void everyFlipClockHasAPictureInOrder() {
        List<FlipClockStyle> clocks = new ArrayList<>();
        for (ScreensaverLook look : ScreensaverLook.values()) {
            if (look.clock != null) {
                clocks.add(look.clock);
                assertTrue(look.picture != 0);
            }
        }
        assertEquals(java.util.Arrays.asList(FlipClockStyle.values()), clocks);
    }
}
