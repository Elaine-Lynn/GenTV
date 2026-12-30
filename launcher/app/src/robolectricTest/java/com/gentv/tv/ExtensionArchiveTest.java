package com.gentv.tv;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class ExtensionArchiveTest {
    private static final String PACKAGE = "com.gentv.weather";
    private final Application app = RuntimeEnvironment.getApplication();

    @Test public void unsignedMetadataCanIdentifyIncompatibilityButCannotAuthorizeInstallation() throws Exception {
        File apk = new File(app.getCacheDir(), "weather.apk");
        Files.write(apk.toPath(), new byte[]{1, 2, 3});
        byte[] signer = {4, 5, 6};
        String expected = UpdatePackage.sha256Hex(signer);
        ExtensionCatalog.Apk legacy = new ExtensionCatalog.Apk("", "weather.apk", "1.0.0", 1, 0,
                "", 3, "", expected);
        assertEquals(ExtensionCatalog.Apk.Check.INVALID, check(legacy, apk, 25));

        PackageInfo info = new PackageInfo();
        info.packageName = PACKAGE;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.minSdkVersion = 26;
        shadowOf(app.getPackageManager()).setPackageArchiveInfo(apk.getPath(), info);
        assertEquals(ExtensionCatalog.Apk.Check.UNSUPPORTED_ANDROID, check(legacy, apk, 25));
        assertEquals(ExtensionCatalog.Apk.Check.INVALID, check(legacy, apk, 26));
        info.signatures = new Signature[]{new Signature(new byte[]{8})};
        assertEquals(ExtensionCatalog.Apk.Check.INVALID, check(legacy, apk, 26));
        info.signatures = new Signature[]{new Signature(signer)};
        assertEquals(ExtensionCatalog.Apk.Check.VERIFIED, check(legacy, apk, 26));
        info.packageName = "other.app";
        assertEquals(ExtensionCatalog.Apk.Check.INVALID, check(legacy, apk, 25));
    }

    private ExtensionCatalog.Apk.Check check(ExtensionCatalog.Apk listed, File apk, int sdk) {
        int minimum = HomeContentSettingsActivity.archiveMinSdk(app, apk, PACKAGE);
        return listed.check(sdk, minimum, () -> UpdatePackage.matchesCertificate(app, apk, PACKAGE, listed.certificate));
    }
}
