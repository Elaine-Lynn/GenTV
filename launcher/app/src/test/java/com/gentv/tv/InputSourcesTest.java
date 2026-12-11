package com.gentv.tv;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class InputSourcesTest {
    @Test public void mapsTheLastInputComponent() {
        assertEquals(Integer.valueOf(25), InputSources.mapped(
                Collections.singletonList("HW7=25"), "service/.Hdmi/HW7"));
    }

    @Test public void trimsMappingWhitespace() {
        assertEquals(Integer.valueOf(25), InputSources.mapped(
                Collections.singletonList(" HW7 = 25 "), "service/.Hdmi/HW7"));
    }

    @Test public void aDashHidesAnInput() {
        assertEquals(Integer.valueOf(-1), InputSources.mapped(
                Collections.singletonList("HW8=-"), "service/.Hdmi/HW8"));
    }

    @Test public void anUnknownOrMalformedInputIsNotMapped() {
        assertNull(InputSources.mapped(Arrays.asList("HW5=23", "HW7=nope"), "service/.Hdmi/HW6"));
        assertNull(InputSources.mapped(Collections.singletonList("HW7=nope"), "service/.Hdmi/HW7"));
        assertNull(InputSources.mapped(null, "service/.Hdmi/HW7"));
    }

    @Test public void xiaomiDroidLogicUsesTheFirmwareOrderForTheLabelAndPlayer() {
        Integer source = InputSources.xiaomiHdmiSource(
                "com.droidlogic.tvinput/.services.Hdmi3InputService/HW7", "HDMI3", port -> {
                    assertEquals(3, port);
                    return " 23 ";
                });
        assertEquals(Integer.valueOf(23), source);
        assertEquals("HDMI 1", InputSources.xiaomiHdmiLabel(source));
    }

    @Test public void xiaomiDroidLogicRequiresARecognizedHardwarePortAndSourceId() {
        String port = "com.droidlogic.tvinput/.services.Hdmi1InputService/HW5";
        assertNull(InputSources.xiaomiHdmiSource(port, "HDMI 1", index -> "26"));
        assertNull(InputSources.xiaomiHdmiSource(port, "HDMI 10", index -> "23"));
        assertNull(InputSources.xiaomiHdmiSource(port, "HDMI 1", index -> null));
        assertNull(InputSources.xiaomiHdmiSource("other/.Hdmi/HW5", "HDMI 1", index -> "23"));
    }

    @Test public void hidesOnlyTheOppoM632PhantomPorts() {
        assertTrue(InputSources.hiddenByFirmware("OPPOCNM632", "com.mediatek.tvinput/.Component/HW3"));
        assertTrue(InputSources.hiddenByFirmware("OPPOCNM632", "com.mediatek.tvinput/.Vga/HW4"));
        assertFalse(InputSources.hiddenByFirmware("OPPOCNM632", "com.mediatek.tvinput/.Av/HW2"));
        assertFalse(InputSources.hiddenByFirmware("different", "com.mediatek.tvinput/.Component/HW3"));
        assertFalse(InputSources.hiddenByFirmware("OPPOCNM632", "other/.Input/HW4"));
    }
}
