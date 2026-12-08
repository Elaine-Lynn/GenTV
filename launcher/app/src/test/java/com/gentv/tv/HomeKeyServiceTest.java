package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HomeKeyServiceTest {
    @Test public void onlyHomeDialogClosureTriggersGuardReturn() {
        assertTrue(HomeKeyService.isHomeDialogReason("homekey"));
        assertFalse(HomeKeyService.isHomeDialogReason("recentapps"));
        assertFalse(HomeKeyService.isHomeDialogReason("assist"));
        assertFalse(HomeKeyService.isHomeDialogReason(null));
    }
    @Test public void blockedHomeIntentFallsBackToExplicitActivity() {
        assertTrue(HomeKeyService.homeNeedsExplicitComponent(false, false));
        assertTrue(HomeKeyService.homeNeedsExplicitComponent(true, false));
    }

    @Test public void normalHomeAndExistingStockTaskStrategyArePreserved() {
        assertFalse(HomeKeyService.homeNeedsExplicitComponent(false, true));
        assertTrue(HomeKeyService.homeNeedsExplicitComponent(true, true));
    }

    @Test public void explicitGuardReturnResetsHomeButOrdinaryAppReturnDoesNot() {
        assertTrue(HomeKeyService.isHomeReturn(false, HomeKeyService.ACTION_RETURN_HOME));
        assertTrue(HomeKeyService.isHomeReturn(true, "android.intent.action.MAIN"));
        assertFalse(HomeKeyService.isHomeReturn(false, "android.intent.action.MAIN"));
        assertFalse(HomeKeyService.isHomeReturn(false, null));
    }
    private static final long SOON = 45_000L;

    @Test public void aTapIsAShortPress() {
        assertTrue(HomeKeyService.isShortPress(1_000, 1_120, 400));
    }

    @Test public void holdingPastTheTimeoutIsALongPress() {
        assertFalse(HomeKeyService.isShortPress(1_000, 1_400, 400));
        assertFalse(HomeKeyService.isShortPress(1_000, 3_000, 400));
    }

    @Test public void firstBindOfANewBootProbes() {
        assertTrue(HomeKeyService.firstBindAfterBoot(12, 11, SOON));
        assertTrue(HomeKeyService.firstBindAfterBoot(1, -1, SOON));
    }

    @Test public void desktopGuardProbesAtBootWithoutOptionalPowerOnRedirects() {
        assertTrue(HomeKeyService.needsBootProbe(true, false, false));
        assertTrue(HomeKeyService.needsBootProbe(false, true, false));
        assertTrue(HomeKeyService.needsBootProbe(false, false, true));
        assertFalse(HomeKeyService.needsBootProbe(false, false, false));
    }

    @Test public void aRebindInTheSameBootDoesNot() {
        assertFalse(HomeKeyService.firstBindAfterBoot(12, 12, SOON));
    }

    @Test public void aBindLongAfterBootDoesNot() {
        assertFalse(HomeKeyService.firstBindAfterBoot(12, 11, HomeKeyService.BOOT_WINDOW_MS));
    }

    @Test public void noBootCountMeansNoProbe() {
        assertFalse(HomeKeyService.firstBindAfterBoot(-1, -1, SOON));
    }

    private static final String TV = "com.mediatek.wwtv.tvcenter";

    @Test public void liveTvBeforeAnyKeyGoesHome() {
        assertTrue(HomeKeyService.powerOnRedirect(TV, TV, SOON, HomeKeyService.BOOT_WINDOW_MS));
    }

    @Test public void otherAppsAndInputsAreLeftAlone() {
        assertFalse(HomeKeyService.powerOnRedirect(TV, "com.netflix.ninja", SOON, HomeKeyService.BOOT_WINDOW_MS));
        assertFalse(HomeKeyService.powerOnRedirect(TV, null, SOON, HomeKeyService.BOOT_WINDOW_MS));
    }

    @Test public void afterAKeyOrTheWindowLiveTvStays() {
        assertFalse(HomeKeyService.powerOnRedirect(TV, TV, SOON, 0));
        assertFalse(HomeKeyService.powerOnRedirect(TV, TV, HomeKeyService.BOOT_WINDOW_MS, HomeKeyService.BOOT_WINDOW_MS));
    }

    @Test public void offMeansNothing() {
        assertFalse(HomeKeyService.powerOnRedirect("", TV, SOON, HomeKeyService.BOOT_WINDOW_MS));
    }

    @Test public void alwaysGoesHomeAfterScreenOnUntilAKey() {
        assertTrue(HomeKeyService.stillArmed(SOON, SOON + HomeKeyService.SCREEN_ON_WINDOW_MS));
        assertFalse(HomeKeyService.stillArmed(SOON, 0));
    }
}
