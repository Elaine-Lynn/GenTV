package com.gentv.tv;
import android.content.SharedPreferences;
import org.json.JSONObject;
import org.junit.Test;
import java.lang.reflect.Proxy;
import static org.junit.Assert.*;
public class UpdatePolicyTest {
    @Test public void updatePromptsDefaultToOnAndManualChecksDoNotReadThePreference() {
        assertTrue(Config.autoUpdatePrompts(updatePreferences(null)));
        assertFalse(Config.autoUpdatePrompts(updatePreferences(false)));
        assertTrue(TvCloud.mayShowUpdate(null, false));
    }

    private static SharedPreferences updatePreferences(Boolean saved) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    assertEquals("getBoolean", method.getName());
                    assertEquals(Config.AUTO_UPDATE_PROMPTS_KEY, args[0]);
                    return saved == null ? args[1] : saved;
                });
    }

    @Test public void optionalAndCurrentNeverBlock() { assertFalse(UpdatePolicy.required(15,16,0,false)); assertFalse(UpdatePolicy.required(16,16,16,true)); }
    @Test public void minimumAndForcedReleaseBlockOldVersions() { assertTrue(UpdatePolicy.required(15,16,16,false)); assertTrue(UpdatePolicy.required(15,16,0,true)); assertFalse(UpdatePolicy.required(15,16,15,false)); }
    @Test(expected=IllegalArgumentException.class) public void inconsistentMinimumIsRejected() { UpdatePolicy.required(15,16,17,true); }
    @Test public void oldReleaseWithHigherSdkIsStillCurrent() { assertTrue(UpdatePolicy.compatible(35,34,26,19)); }
    @Test public void newerReleaseMustSupportDeviceSdk() { assertFalse(UpdatePolicy.compatible(35,36,26,19)); assertTrue(UpdatePolicy.compatible(35,36,17,19)); }

    @Test public void failedChecksWaitLongerEachTimeUpToADay() {
        long minute = 60_000L, uptime = 30L * 24 * 60 * minute;
        int[] minutes = {5, 5, 15, 60, 360, 1440, 1440};
        for (int failures = 0; failures < minutes.length; failures++) {
            assertTrue(UpdatePolicy.retryPaused(0, failures, uptime));
            assertTrue(UpdatePolicy.retryPaused(minutes[failures] * minute - 1, failures, uptime));
            assertFalse(UpdatePolicy.retryPaused(minutes[failures] * minute, failures, uptime));
        }
        assertFalse(UpdatePolicy.retryPaused(1440 * minute, Integer.MAX_VALUE, uptime));
    }
    @Test public void retryPauseEndsWithTheBootOrAClockSetBack() {
        assertFalse(UpdatePolicy.retryPaused(120_000, 5, 60_000));
        assertFalse(UpdatePolicy.retryPaused(-1, 5, 900_000));
    }

    @Test public void missingOrUnknownLevelIsStandard() {
        assertEquals(UpdatePolicy.STANDARD, UpdatePolicy.level(""));
        assertEquals(UpdatePolicy.STANDARD, UpdatePolicy.level("loud"));
        assertEquals(UpdatePolicy.STANDARD, UpdatePolicy.level("", 15, 16, 0, false));
        for (int level = UpdatePolicy.BADGE; level <= UpdatePolicy.FORCE; level++)
            assertEquals(level, UpdatePolicy.level(UpdatePolicy.name(level)));
    }
    @Test public void legacyForceFieldsWinOverALowerLevel() {
        assertEquals(UpdatePolicy.FORCE, UpdatePolicy.level("badge", 15, 16, 0, true));
        assertEquals(UpdatePolicy.FORCE, UpdatePolicy.level("standard", 15, 16, 16, false));
        assertEquals(UpdatePolicy.FORCE, UpdatePolicy.level("force", 15, 16, 0, false));
    }
    @Test public void cloudRecognizesAllThreeMandatoryPoliciesOnlyForNewerReleases() throws Exception {
        long current = BuildConfig.VERSION_CODE;
        JSONObject update = new JSONObject().put("versionCode", current + 1);
        assertEquals(UpdatePolicy.STANDARD, TvCloud.promptLevel(update));
        update.put("updatePrompt", "force");
        assertEquals(UpdatePolicy.FORCE, TvCloud.promptLevel(update));
        update.put("updatePrompt", "badge").put("forceUpdate", true);
        assertEquals(UpdatePolicy.FORCE, TvCloud.promptLevel(update));
        update.put("forceUpdate", false).put("minSupportedVersionCode", current + 1);
        assertEquals(UpdatePolicy.FORCE, TvCloud.promptLevel(update));
        update.put("versionCode", current).put("minSupportedVersionCode", current).put("forceUpdate", true);
        assertEquals(UpdatePolicy.BADGE, TvCloud.promptLevel(update));
    }
    @Test public void forceNeverAppliesToACurrentInstall() {
        assertEquals(UpdatePolicy.PERSISTENT, UpdatePolicy.level("force", 16, 16, 0, true));
        assertEquals(UpdatePolicy.BADGE, UpdatePolicy.level("badge", 16, 16, 0, false));
    }
    @Test public void badgeNeverPromptsAndStandardHonoursTheSkippedVersion() {
        assertFalse(UpdatePolicy.prompts(UpdatePolicy.BADGE, 15, 16, 0));
        assertTrue(UpdatePolicy.prompts(UpdatePolicy.STANDARD, 15, 16, 0));
        assertFalse(UpdatePolicy.prompts(UpdatePolicy.STANDARD, 15, 16, 16));
        assertTrue("a newer release than the skipped one prompts again", UpdatePolicy.prompts(UpdatePolicy.STANDARD, 15, 17, 16));
        assertTrue(UpdatePolicy.prompts(UpdatePolicy.PERSISTENT, 15, 16, 16));
        assertTrue(UpdatePolicy.prompts(UpdatePolicy.FORCE, 15, 16, 16));
        assertFalse(UpdatePolicy.prompts(UpdatePolicy.FORCE, 16, 16, 0));
    }
    @Test public void onlyStandardSkipsAndOnlyForceCannotClose() {
        assertFalse(UpdatePolicy.skippable(UpdatePolicy.BADGE));
        assertTrue(UpdatePolicy.skippable(UpdatePolicy.STANDARD));
        assertFalse(UpdatePolicy.skippable(UpdatePolicy.PERSISTENT));
        assertFalse(UpdatePolicy.skippable(UpdatePolicy.FORCE));
        assertTrue(UpdatePolicy.dismissible(UpdatePolicy.PERSISTENT));
        assertFalse(UpdatePolicy.dismissible(UpdatePolicy.FORCE));
    }
    @Test public void persistentPromptsAfterEveryBoot() {
        assertTrue(UpdatePolicy.promptsAtBoot(UpdatePolicy.PERSISTENT, 15, 16));
        assertFalse(UpdatePolicy.promptsAtBoot(UpdatePolicy.STANDARD, 15, 16));
        assertFalse(UpdatePolicy.promptsAtBoot(UpdatePolicy.PERSISTENT, 16, 16));
        long boot = 1_796_000_000_000L;
        assertTrue("never prompted", UpdatePolicy.rebooted(3, -1, 50_000, -1, boot, 0));
        assertTrue(UpdatePolicy.rebooted(4, 3, 900_000, 60_000, boot, boot));
        assertFalse(UpdatePolicy.rebooted(3, 3, 900_000, 60_000, boot, boot));
        assertTrue("no boot count: uptime went back", UpdatePolicy.rebooted(-1, -1, 30_000, 600_000, boot, boot - 3_600_000));
        assertFalse("no boot count: same boot", UpdatePolicy.rebooted(-1, -1, 900_000, 600_000, boot + 40, boot));
        assertTrue("no boot count: a slower boot started later", UpdatePolicy.rebooted(-1, -1, 40_000, 28_000, boot + 180_000, boot));
    }
}
