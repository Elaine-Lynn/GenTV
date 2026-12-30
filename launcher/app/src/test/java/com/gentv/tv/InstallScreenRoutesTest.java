package com.gentv.tv;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class InstallScreenRoutesTest {
    private static InstallScreenRoutes.Candidate candidate(String pkg, String name, boolean system,
                                                          boolean privileged, boolean view) {
        return new InstallScreenRoutes.Candidate(pkg, name, system, privileged, view);
    }

    @Test public void systemFileManagerCannotHideTheRealInstallAction() {
        InstallScreenRoutes.Candidate files = candidate("vendor.files", "ApkViewer", true, false, true);
        InstallScreenRoutes.Candidate installer = candidate("vendor.setup", "Install", true, false, false);
        assertEquals(Collections.singletonList(installer), InstallScreenRoutes.select(Arrays.asList(files, installer)));
    }

    @Test public void viewRouteOfActualInstallerRetainsVendorCompatibilityAndInstallFallback() {
        InstallScreenRoutes.Candidate files = candidate("vendor.files", "Open", true, false, true);
        InstallScreenRoutes.Candidate view = candidate("vendor.setup", "ViewInstall", true, false, true);
        InstallScreenRoutes.Candidate install = candidate("vendor.setup", "PackageInstall", true, false, false);
        List<InstallScreenRoutes.Candidate> routes = InstallScreenRoutes.select(Arrays.asList(files, install, view));
        assertEquals(Arrays.asList(view, install), routes);
    }

    @Test public void privilegedVendorInstallerWithOnlyViewNeedsNoKnownPackageName() {
        InstallScreenRoutes.Candidate vendor = candidate("custom.firmware.setup", "OpenApk", true, true, true);
        assertEquals(Collections.singletonList(vendor), InstallScreenRoutes.select(Collections.singletonList(vendor)));
    }

    @Test public void privilegedViewerCannotOutrankADeclaredInstaller() {
        InstallScreenRoutes.Candidate files = candidate("vendor.files", "ApkViewer", true, true, true);
        InstallScreenRoutes.Candidate installer = candidate("vendor.setup", "Install", true, false, false);
        assertEquals(Arrays.asList(installer, files), InstallScreenRoutes.select(Arrays.asList(files, installer)));
    }

    @Test public void unrelatedThirdPartyInstallActionDoesNotQualifySystemViewer() {
        InstallScreenRoutes.Candidate files = candidate("vendor.files", "Open", true, false, true);
        InstallScreenRoutes.Candidate thirdParty = candidate("vendor.files", "Install", false, false, false);
        assertTrue(InstallScreenRoutes.select(Arrays.asList(files, thirdParty)).isEmpty());
    }

    @Test public void loneSystemViewerAndNoHandlersLeaveNoExplicitInstallRoute() {
        assertTrue(InstallScreenRoutes.select(Collections.singletonList(
                candidate("vendor.files", "Open", true, false, true))).isEmpty());
        assertTrue(InstallScreenRoutes.select(Collections.emptyList()).isEmpty());
    }

    @Test public void onlyVerifiedZmFileViewerSkipsSessions() {
        String stock = "com.android.packageinstaller";
        InstallScreenRoutes.Candidate zm = candidate(stock, "com.zm.packageinstaller.PkgInstallerAct", true, false, true);
        InstallScreenRoutes.Candidate install = candidate(stock, "Install", true, false, false);
        assertSame(zm, InstallScreenRoutes.zmInstaller(Arrays.asList(zm, install)));
        InstallScreenRoutes.Candidate vendor = candidate("com.zm.packageinstaller", "View", true, true, true);
        assertSame(vendor, InstallScreenRoutes.zmInstaller(Collections.singletonList(vendor)));
        assertNull(InstallScreenRoutes.zmInstaller(Arrays.asList(
                candidate(stock, "com.android.packageinstaller.InstallStart", true, true, true), install, vendor)));
        assertNull(InstallScreenRoutes.zmInstaller(Collections.singletonList(
                candidate("com.zm.packageinstaller", "PkgInstallerAct", false, true, true))));
        assertNull(InstallScreenRoutes.zmInstaller(Collections.singletonList(
                candidate("vendor.files", "vendor.files.PkgInstallerAct", true, true, true))));
        assertNull(InstallScreenRoutes.zmInstaller(Collections.singletonList(install)));
    }
}
