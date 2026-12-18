package com.gentv.weather;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.gentv.weather.HomeHostTrust.HomeActivity;
import com.gentv.weather.HomeHostTrust.PackageState;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class HomeHostTrustTest {
    private static final int CALLER_UID = 12001;
    private static final String ORIGINAL = "com.gentv.tv";
    private static final String DERIVATIVE = "com.example.fork.home";

    private final TestPackages packages = new TestPackages();

    @Test
    public void acceptsBothHomeCandidatesWithoutADefaultOrSigningPin() {
        packages.install(ORIGINAL, new PackageState(CALLER_UID, true, null));
        packages.install(DERIVATIVE, new PackageState(CALLER_UID + 1, true, null));
        packages.homes.add(new HomeActivity(ORIGINAL, CALLER_UID, true));
        packages.homes.add(new HomeActivity(DERIVATIVE, CALLER_UID + 1, true));

        assertEquals(ORIGINAL, resolve(CALLER_UID));
        assertEquals(DERIVATIVE, resolve(CALLER_UID + 1));
    }

    @Test
    public void rejectsNormalAppsEvenWhenAnotherPackageProvidesHome() {
        packages.install(DERIVATIVE, new PackageState(CALLER_UID, true, null));
        packages.install(ORIGINAL, new PackageState(CALLER_UID + 1, true, null));
        packages.homes.add(new HomeActivity(ORIGINAL, CALLER_UID + 1, true));

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsUidMappedToMultiplePackages() {
        packages.install(DERIVATIVE, new PackageState(CALLER_UID, true, null));
        packages.homes.add(new HomeActivity(DERIVATIVE, CALLER_UID, true));
        packages.byUid.put(CALLER_UID, new String[]{DERIVATIVE, "com.example.another"});

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsSharedUserIdEvenWhenOnlyOnePackageIsVisible() {
        packages.install(DERIVATIVE, new PackageState(CALLER_UID, true, "com.example.shared"));
        packages.homes.add(new HomeActivity(DERIVATIVE, CALLER_UID, true));

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsDisabledPackage() {
        packages.install(DERIVATIVE, new PackageState(CALLER_UID, false, null));
        packages.homes.add(new HomeActivity(DERIVATIVE, CALLER_UID, true));

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsDisabledHomeActivity() {
        packages.install(DERIVATIVE, new PackageState(CALLER_UID, true, null));
        HomeActivity home = new HomeActivity(DERIVATIVE, CALLER_UID, true);
        packages.homes.add(home);
        assertEquals(DERIVATIVE, resolve(CALLER_UID));

        // PackageManager omits this activity from the enabled Home query once disabled.
        packages.homes.remove(home);

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsUnexportedHomeActivity() {
        packages.install(DERIVATIVE, new PackageState(CALLER_UID, true, null));
        packages.homes.add(new HomeActivity(DERIVATIVE, CALLER_UID, false));

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsInvalidAndUnknownUids() {
        assertNull(resolve(-1));
        assertNull(resolve(0));
        assertNull(resolve(CALLER_UID));
    }

    private String resolve(int uid) {
        return HomeHostTrust.resolveTrustedHostPackage(packages, uid);
    }

    private static final class TestPackages implements HomeHostTrust.PackageQuery {
        private final Map<Integer, String[]> byUid = new HashMap<>();
        private final Map<String, PackageState> states = new HashMap<>();
        private final List<HomeActivity> homes = new ArrayList<>();

        void install(String packageName, PackageState state) {
            byUid.put(state.uid(), new String[]{packageName});
            states.put(packageName, state);
        }

        @Override
        public String[] packagesForUid(int uid) {
            return byUid.get(uid);
        }

        @Override
        public PackageState packageState(String packageName) {
            return states.get(packageName);
        }

        @Override
        public List<HomeActivity> enabledHomeActivities() {
            return homes;
        }
    }
}
