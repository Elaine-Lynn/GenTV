package com.gentv.tv;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FirmwareDisplayPolicyTest {
    @Test public void backlightProbeRequiresMovementAndRestoration() {
        assertTrue(MitvBacklight.probeMatches(48, 1, 49, 48));
        assertTrue(MitvBacklight.probeMatches(60, -1, 59, 60));
        assertFalse(MitvBacklight.probeMatches(48, 1, 48, 48));
        assertFalse(MitvBacklight.probeMatches(48, 1, 47, 48));
        assertFalse(MitvBacklight.probeMatches(48, 1, 49, null));
        assertFalse(MitvBacklight.probeMatches(48, 1, 49, 55));
    }

    @Test public void aHighPrioritySetupIsNotAStockHome() {
        assertTrue(DesktopGuardPolicy.firmwareSetup(6, "com.sony.dtv", ".UpgradeSetup"));
        assertTrue(DesktopGuardPolicy.firmwareSetup(1, "com.vendor", ".Provisioning"));
        assertFalse(DesktopGuardPolicy.firmwareSetup(0, "com.sony.dtv", ".UpgradeSetup"));
        assertFalse(DesktopGuardPolicy.firmwareSetup(6, "com.sony.dtv", ".Launcher"));
    }

    @Test public void preservesTheSonyTvPlayerOnSonyFirmware() {
        assertTrue(DesktopGuardPolicy.sonyTvInput("Sony", "com.sony.dtv.tvx"));
        assertFalse(DesktopGuardPolicy.sonyTvInput("Sony", "com.sony.dtv.launcher"));
        assertFalse(DesktopGuardPolicy.sonyTvInput("Other", "com.sony.dtv.tvx"));
    }
}
