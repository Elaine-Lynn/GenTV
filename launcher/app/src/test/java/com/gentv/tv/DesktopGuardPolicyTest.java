package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopGuardPolicyTest {
    @Test public void freshHomeRequestSurvivesAProcessKillButCannotReplayAfterBootOrDelay() {
        assertTrue(DesktopGuardPolicy.pendingHomeReturn(true, true, true, true, 1500));
        assertTrue(DesktopGuardPolicy.pendingHomeReturn(true, true, true, true, 11000));
        assertFalse(DesktopGuardPolicy.pendingHomeReturn(true, true, true, true, 30001));
        assertFalse(DesktopGuardPolicy.pendingHomeReturn(true, true, true, true, -1));
        assertFalse(DesktopGuardPolicy.pendingHomeReturn(true, true, true, false, 1500));
    }

    @Test public void pendingHomeDoesNotOverrideDisabledLockedOrSleepingState() {
        assertFalse(DesktopGuardPolicy.pendingHomeReturn(false, true, true, true, 100));
        assertFalse(DesktopGuardPolicy.pendingHomeReturn(true, false, true, true, 100));
        assertFalse(DesktopGuardPolicy.pendingHomeReturn(true, true, false, true, 100));
    }
    @Test public void knownHomeTrampolineHasOnlyItsVerifiedMainActivityAlias() {
        assertEquals("com.dangbei.leard.leradlauncher.ui.main.MainActivity",
                DesktopGuardPolicy.stockHomeAlias("com.dangbei.leard.leradlauncher"));
        assertEquals("", DesktopGuardPolicy.stockHomeAlias("com.android.settings"));
        assertEquals("", DesktopGuardPolicy.stockHomeAlias("com.dangbei.leard.leradlauncher.fake"));
    }
    @Test public void enablingAndDisablingPreserveEveryOtherService() {
        String others = "com.reader/.Reader:com.gentv.tv/.OtherService:com.remote/.Keys";
        String mine = "com.gentv.tv/.HomeKeyService";
        String full = "com.gentv.tv/com.gentv.tv.HomeKeyService";
        assertEquals(others+":"+mine,DesktopGuardServices.merge(others,"com.gentv.tv","com.gentv.tv.HomeKeyService",true));
        assertEquals(others,DesktopGuardServices.merge(others+":"+mine+":"+full,"com.gentv.tv","com.gentv.tv.HomeKeyService",false));
        assertEquals(others+":"+mine,DesktopGuardServices.merge(others+":"+full,"com.gentv.tv","com.gentv.tv.HomeKeyService",true));
        assertEquals("",DesktopGuardServices.merge(null,"com.gentv.tv","com.gentv.tv.HomeKeyService",false));
    }
    @Test public void anotherLauncherCountsOnlyOnceGenTvIsTheDefaultHome() {
        String own = "com.gentv.tv";
        // GenTV is the default Home: an installed launcher (Aerial) is returned from too.
        assertTrue(DesktopGuardPolicy.homeTarget(false, own, "app.orchard.tv", own));
        // Another launcher is the default Home: only firmware Homes and that default count, not other launchers.
        assertFalse(DesktopGuardPolicy.homeTarget(false, "com.vendor.home", "app.orchard.tv", own));
        assertTrue(DesktopGuardPolicy.homeTarget(false, "com.vendor.home", "com.vendor.home", own));
        assertTrue(DesktopGuardPolicy.homeTarget(true, "", "com.android.tv.launcher", own));
        // GenTV's own Home is never a target.
        assertFalse(DesktopGuardPolicy.homeTarget(true, own, own, own));
        assertFalse(DesktopGuardPolicy.homeTarget(false, own, null, own));
    }
    @Test public void defaultOffAndStandbyNeverTakeOver() {
        assertFalse(DesktopGuardPolicy.redirect(false,true,true,false,5000,0));
        assertFalse(DesktopGuardPolicy.redirect(true,false,true,false,5000,0));
    }
    @Test public void appsSettingsAndDeliberateStockVisitsRemainUsable() {
        assertFalse(DesktopGuardPolicy.redirect(true,true,false,false,5000,0));
        assertFalse(DesktopGuardPolicy.redirect(true,true,true,true,5000,0));
        assertTrue(DesktopGuardPolicy.redirect(true,true,true,false,5000,0));
    }
    @Test public void repeatedHomeWindowsDoNotCauseLaunchLoop() {
        assertFalse(DesktopGuardPolicy.redirect(true,true,true,false,5001,5000));
        assertTrue(DesktopGuardPolicy.redirect(true,true,true,false,6100,5000));
        assertFalse(DesktopGuardPolicy.redirect(true,true,true,false,1,5000));
    }
    @Test public void recoveryRequiresHomeToHaveBeenVisibleInThisBoot() {
        assertTrue(DesktopGuardPolicy.recover(true,true,true,true,true,2*60*60*1000L));
        assertFalse(DesktopGuardPolicy.recover(true,true,true,false,true,100));
        assertFalse(DesktopGuardPolicy.recover(true,true,true,true,false,100));
        assertFalse(DesktopGuardPolicy.recover(true,true,true,true,true,-1));
    }
    @Test public void recoveryDoesNotWakeLockedStandbyOrOptedOutDevice() {
        assertFalse(DesktopGuardPolicy.recover(false,true,true,true,true,100));
        assertFalse(DesktopGuardPolicy.recover(true,false,true,true,true,100));
        assertFalse(DesktopGuardPolicy.recover(true,true,false,true,true,100));
    }
}
