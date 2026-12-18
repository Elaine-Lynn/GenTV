package com.gentv.tv;

import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

import static com.gentv.tv.HaierYunOs.SourcePress.Result.*;
import static org.junit.Assert.*;

public class NativeDeviceRoutesTest {
    @Test public void onlySmartisanSettingsNamespaceGetsPriority() {
        assertTrue(DeviceNativeRoutes.smartisanSettingsClass("com.smartisan.settings.launch.MainSettingsActivity"));
        assertFalse(DeviceNativeRoutes.smartisanSettingsClass("com.smartisan.settingsfake.MainActivity"));
        assertFalse(DeviceNativeRoutes.smartisanSettingsClass("com.android.settings.Settings"));
        assertFalse(DeviceNativeRoutes.smartisanSettingsClass(null));
    }

    @Test public void tclKeepsTheSettingsServiceFirstAndRetriesInTvApp() {
        List<String> attempted = new ArrayList<>();
        assertTrue(DeviceNativeRoutes.tryTclSourcePackages(pkg -> {
            attempted.add(pkg);
            return pkg.equals("com.tcl.tv");
        }));
        assertEquals(Arrays.asList("com.tcl.settings", "com.tcl.tv"), attempted);
        attempted.clear();
        assertTrue(DeviceNativeRoutes.tryTclSourcePackages(attempted::add));
        assertEquals(Collections.singletonList("com.tcl.settings"), attempted);
        assertFalse(DeviceNativeRoutes.tryTclSourcePackages(pkg -> false));
    }

    @Test public void haierRequiresModelAndroidNineAndSystemYunOsHome() {
        assertTrue(HaierYunOs.matchesFirmware("HRA982_ALI7G_A", 28, () -> true));
        assertFalse(HaierYunOs.matchesFirmware("HRA982_ALI7G_A", 28, () -> false));
        assertFalse(HaierYunOs.matchesFirmware("HRA982_ALI7G_A", 27, () -> { throw new AssertionError(); }));
        assertFalse(HaierYunOs.matchesFirmware("L65F8", 28, () -> { throw new AssertionError(); }));
    }

    @Test public void haierHardwarePortIsParsedOnlyFromDroidLogicIds() {
        assertEquals(Integer.valueOf(5), InputSources.droidLogicPort("com.droidlogic.tvinput/.HdmiInputService/HW5"));
        assertNull(InputSources.droidLogicPort("com.mediatek.tvinput/.HdmiInputService/HW5"));
        assertNull(InputSources.droidLogicPort("com.droidlogic.tvinput/.HdmiInputService/HW999999999999"));
        assertNull(InputSources.droidLogicPort("com.droidlogic.tvinput/.HdmiInputService/HW5/child"));
    }

    @Test public void haierSourceOpensOnMatchingReleaseAndPassesTheNextPressOffHome() {
        HaierYunOs.SourcePress press = new HaierYunOs.SourcePress();
        assertTrue(HaierYunOs.sourceButton(KeyEvent.KEYCODE_TV_INPUT, 0));
        assertTrue(HaierYunOs.sourceButton(KeyEvent.KEYCODE_UNKNOWN, 186));
        assertFalse(HaierYunOs.sourceButton(KeyEvent.KEYCODE_SETTINGS, 192));
        assertEquals(CONSUME, press.handle(1, 178, 186, KeyEvent.ACTION_DOWN, 0, 10, 1, true, false));
        assertEquals(CONSUME, press.handle(1, 178, 186, KeyEvent.ACTION_DOWN, 1, 10, 1, true, false));
        assertEquals(PASS, press.handle(2, 178, 186, KeyEvent.ACTION_UP, 0, 10, 1, true, false));
        assertEquals(OPEN, press.handle(1, 178, 186, KeyEvent.ACTION_UP, 0, 10, 1, true, false));
        assertEquals(PASS, press.handle(1, 178, 186, KeyEvent.ACTION_DOWN, 0, 30, 2, false, false));
        assertEquals(PASS, press.handle(1, 178, 186, KeyEvent.ACTION_UP, 0, 30, 2, false, false));
    }

    @Test public void haierCancelsOnLostFocusLockOrCanceledRelease() {
        HaierYunOs.SourcePress press = new HaierYunOs.SourcePress();
        press.handle(1, 178, 186, KeyEvent.ACTION_DOWN, 0, 10, 1, true, false);
        assertEquals(CONSUME, press.handle(1, 178, 186, KeyEvent.ACTION_UP, 0, 10, 2, true, false));
        press.handle(1, 178, 186, KeyEvent.ACTION_DOWN, 0, 20, 2, true, false);
        assertEquals(CONSUME, press.handle(1, 178, 186, KeyEvent.ACTION_UP, 0, 20, 2, false, false));
        press.handle(1, 178, 186, KeyEvent.ACTION_DOWN, 0, 30, 2, true, false);
        assertEquals(CONSUME, press.handle(1, 178, 186, KeyEvent.ACTION_UP, 0, 30, 2, true, true));
    }

    @Test public void onlyKnownMiTv4sFirmwareSkipsBrokenEthernetActivity() {
        assertTrue(DeviceNativeRoutes.brokenMiTvEthernet("xmen", "8.3.27.355", 23));
        assertTrue(DeviceNativeRoutes.brokenMiTvEthernet("xmen", "355", 23));
        assertFalse(DeviceNativeRoutes.brokenMiTvEthernet("xmen", "356", 23));
        assertFalse(DeviceNativeRoutes.brokenMiTvEthernet("xmen", "355", 24));
        assertFalse(DeviceNativeRoutes.brokenMiTvEthernet("other", "355", 23));
    }
}
