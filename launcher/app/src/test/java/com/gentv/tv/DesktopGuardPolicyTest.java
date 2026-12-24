package com.gentv.tv;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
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
        assertEquals("com.ktcp.launcher.activity.LauncherHomeSingleTaskActivity",
                DesktopGuardPolicy.stockHomeAlias("com.ktcp.launcher"));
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
    @Test public void anotherLauncherCountsWhileGenTvOrNobodyIsTheDefaultHome() {
        String own = "com.gentv.tv";
        // GenTV is the default Home: an installed launcher (Aerial) is returned from too.
        assertTrue(DesktopGuardPolicy.homeTarget(false, own, "app.orchard.tv", own, false, false));
        // Nobody is: Android would only show its chooser, so every other launcher counts.
        assertTrue(DesktopGuardPolicy.homeTarget(false, "android", "app.orchard.tv", own, true, false));
        // Another launcher is the default Home: only firmware Homes and that default count, not other launchers.
        assertFalse(DesktopGuardPolicy.homeTarget(false, "com.vendor.home", "app.orchard.tv", own, false, false));
        assertTrue(DesktopGuardPolicy.homeTarget(false, "com.vendor.home", "com.vendor.home", own, false, false));
        assertTrue(DesktopGuardPolicy.homeTarget(true, "", "com.android.tv.launcher", own, false, false));
        // ...unless that launcher's own guard is running: it takes the Home key and opens itself.
        assertTrue(DesktopGuardPolicy.homeTarget(false, "com.vendor.home", "app.orchard.tv", own, false, true));
        // GenTV's own Home is never a target.
        assertFalse(DesktopGuardPolicy.homeTarget(true, own, own, own, false, false));
        assertFalse(DesktopGuardPolicy.homeTarget(false, own, null, own, true, false));
    }
    @Test public void aLauncherWithItsOwnServiceIsFoundInTheEnabledList() {
        assertEquals(new HashSet<>(Arrays.asList("app.orchard.tv", "com.gentv.tv")), DesktopGuardPolicy.servicePackages(
                "app.orchard.tv/app.orchard.tv.guard.HomeGuardService:com.gentv.tv/.HomeKeyService"));
        assertTrue(DesktopGuardPolicy.servicePackages(null).isEmpty());
        assertTrue(DesktopGuardPolicy.servicePackages("null:/x:").isEmpty());
    }
    @Test public void aChooserIsAHomeAnswerThatIsNoLauncher() {
        // Android 9 lists a disabled Home of its own in the chooser's package.
        Set<String> homes = new HashSet<>(Arrays.asList("com.gentv.tv/.MainActivity", "app.orchard.tv/.MainActivity",
                "com.vendor.home/.Home", "android/com.android.internal.app.SystemUserHomeActivity"));
        assertTrue(DesktopGuardPolicy.choosing("android/com.android.internal.app.ResolverActivity", homes, "com.gentv.tv"));
        assertTrue(DesktopGuardPolicy.choosing("com.xgimi.xgimiframeworkui/.resolver.ResolverActivity", homes, "com.gentv.tv"));
        assertFalse(DesktopGuardPolicy.choosing("com.vendor.home/.Home", homes, "com.gentv.tv"));
        assertFalse(DesktopGuardPolicy.choosing("com.gentv.tv/.MainActivity", Collections.emptySet(), "com.gentv.tv"));
        assertFalse(DesktopGuardPolicy.choosing("", homes, "com.gentv.tv"));
    }
    @Test public void aLauncherOpeningRightAfterAReturnIsLookedAtAgain() {
        assertEquals(400, DesktopGuardPolicy.retryAfter(5600, 5000));
        assertEquals(0, DesktopGuardPolicy.retryAfter(6000, 5000));
        assertEquals(0, DesktopGuardPolicy.retryAfter(5600, 0));
        assertEquals(0, DesktopGuardPolicy.retryAfter(1, 5000));
    }
    @Test public void aScreenOpenedByAnotherHomeStillCountsAsThatHome() {
        assertTrue(DesktopGuardPolicy.handedOver("com.vendor.guide", "com.vendor.guide", 800));
        assertFalse(DesktopGuardPolicy.handedOver("com.vendor.guide", "com.vendor.guide", 3000));
        assertFalse(DesktopGuardPolicy.handedOver("com.android.settings", "com.vendor.guide", 800));
        assertFalse(DesktopGuardPolicy.handedOver("", "", 800));
    }
    @Test public void homePressesRepeatedByAnotherGuardAreAnsweredLater() {
        assertEquals(DesktopGuardPolicy.HOME_DELAY_MS, DesktopGuardPolicy.homeDelay(60_000, false));
        assertEquals(DesktopGuardPolicy.HOME_DELAY_MS, DesktopGuardPolicy.homeDelay(-1, false));
        assertTrue(DesktopGuardPolicy.homeDelay(560, false) > 1500);
        assertTrue(DesktopGuardPolicy.homeDelay(-1, true) > 1500);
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
