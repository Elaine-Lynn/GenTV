package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GamepadPassthroughTest {
    // Sources as dumpsys input reports them on a TCL G07.
    @Test public void xboxControllerIsAGamepad() {
        assertTrue(GamepadPassthrough.isGamepad(0x01000511));
    }

    @Test public void voiceRemoteWithJoystickIsNot() {
        assertFalse(GamepadPassthrough.isGamepad(0x01000311));
    }

    @Test public void virtualSearchKeyboardIsNot() {
        assertFalse(GamepadPassthrough.isGamepad(0x00000701));
    }

    @Test public void keypadIsNot() {
        assertFalse(GamepadPassthrough.isGamepad(0x00000101));
    }

    @Test public void aConnectedMouseIsAMouse() {
        assertTrue(GamepadPassthrough.isMouse(0x00002002, true));
        assertTrue(GamepadPassthrough.isMouse(0x00002103, true));   // a keyboard and mouse on one receiver
    }

    @Test public void theTvsOwnPointerIsNot() {
        assertFalse(GamepadPassthrough.isMouse(0x00102002, false));
    }

    @Test public void aRemoteOrTouchpadIsNoMouse() {
        assertFalse(GamepadPassthrough.isMouse(0x00000301, true));
        assertFalse(GamepadPassthrough.isMouse(0x00100008, true));
    }

    @Test public void firmwareThatCastsMotionToKeyIsKnownByAnyBuildName() {
        assertTrue(GamepadPassthrough.castsMotionToKey("T966D5", "T966D5_4K_CN", "Smart TV Pro"));
        assertTrue(GamepadPassthrough.castsMotionToKey("tc8000", "tc8000_ay30a2", null));
    }

    @Test public void otherTclFirmwareKeepsFiltering() {
        // TCL 75Q10L: a mouse never hung it, and without the filter Home shows the TCL launcher first.
        assertFalse(GamepadPassthrough.castsMotionToKey("G07", "tcl_mt5879_cn", "75Q10L"));
        assertFalse(GamepadPassthrough.castsMotionToKey(null, "", null));
    }
}
