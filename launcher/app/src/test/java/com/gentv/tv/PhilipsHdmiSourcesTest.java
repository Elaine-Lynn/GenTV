package com.gentv.tv;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.StringReader;

import static android.media.tv.TvInputManager.INPUT_STATE_CONNECTED;
import static android.media.tv.TvInputManager.INPUT_STATE_DISCONNECTED;
import static org.junit.Assert.assertArrayEquals;

public class PhilipsHdmiSourcesTest {
    @Test public void mapsHisiReceiversToPhysicalPorts() throws Exception {
        String status = "--------------- Ctrl 2.0 ---------------\n"
                + "OffLineDetStatus: port0:On port1:Off\n"
                + "--------------- Ctrl 1.4 ---------------\n"
                + "OffLineDetStatus: port0:Off port1:On\n";
        assertArrayEquals(new int[] {INPUT_STATE_DISCONNECTED, INPUT_STATE_CONNECTED, INPUT_STATE_CONNECTED},
                PhilipsHdmiSources.readStates(new BufferedReader(new StringReader(status))));
    }

    @Test public void missingReceiverStatusRemainsUnknown() throws Exception {
        String status = "--------------- Ctrl 1.4 ---------------\n"
                + "OffLineDetStatus: port0:On\n"
                + "--------------- Ctrl 3.0 ---------------\n"
                + "OffLineDetStatus: port0:Off port1:Off\n";
        assertArrayEquals(new int[] {INPUT_STATE_CONNECTED, -1, -1},
                PhilipsHdmiSources.readStates(new BufferedReader(new StringReader(status))));
    }
}
