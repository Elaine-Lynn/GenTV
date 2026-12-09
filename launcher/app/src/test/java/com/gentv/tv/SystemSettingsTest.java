package com.gentv.tv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.pm.ApplicationInfo;

import org.junit.Test;

public class SystemSettingsTest {
    @Test public void acceptsAStandardSettingsActivity() {
        assertTrue(SystemSettings.isUsableSettingsActivity("com.example.settings.SettingsActivity"));
    }

    @Test public void missingAndStubActivitiesUseTheFallback() {
        assertFalse(SystemSettings.isUsableSettingsActivity(null));
        assertFalse(SystemSettings.isUsableSettingsActivity(""));
        assertFalse(SystemSettings.isUsableSettingsActivity("com.example.settings.CTSDummyActivity"));
    }

    @Test public void onlyAppsTheUserInstalledOfferUninstall() {
        assertTrue(SystemSettings.userInstalled(0));
        assertTrue(SystemSettings.userInstalled(ApplicationInfo.FLAG_HAS_CODE));
        assertFalse(SystemSettings.userInstalled(ApplicationInfo.FLAG_SYSTEM));
        assertFalse(SystemSettings.userInstalled(ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP));
        assertFalse(SystemSettings.userInstalled(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP));
    }
}
