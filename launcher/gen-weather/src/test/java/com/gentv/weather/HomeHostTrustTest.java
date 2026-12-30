package com.gentv.weather;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.gentv.weather.HomeHostTrust.ComponentState;
import com.gentv.weather.HomeHostTrust.HomeActivity;
import com.gentv.weather.HomeHostTrust.HomeCategory;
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
        packages.install(ORIGINAL, CALLER_UID, new PackageState(true, null));
        packages.install(DERIVATIVE, CALLER_UID + 1, new PackageState(true, null));
        packages.addHome(HomeCategory.HOME, ORIGINAL, true, true);
        packages.addHome(HomeCategory.HOME, DERIVATIVE, true, true);

        assertEquals(ORIGINAL, resolve(CALLER_UID));
        assertEquals(DERIVATIVE, resolve(CALLER_UID + 1));
    }

    @Test
    public void rejectsNormalAppsEvenWhenAnotherPackageProvidesHome() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, null));
        packages.install(ORIGINAL, CALLER_UID + 1, new PackageState(true, null));
        packages.addHome(HomeCategory.HOME, ORIGINAL, true, true);

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsUidMappedToMultiplePackages() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, null));
        packages.addHome(HomeCategory.HOME, DERIVATIVE, true, true);
        packages.byUid.put(CALLER_UID, new String[]{DERIVATIVE, "com.example.another"});

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsSharedUserIdEvenWhenOnlyOnePackageIsVisible() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, "com.example.shared"));
        packages.addHome(HomeCategory.HOME, DERIVATIVE, true, true);

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsDisabledPackage() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(false, null));
        packages.addHome(HomeCategory.HOME, DERIVATIVE, true, true);

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsDisabledHomeActivity() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, null));
        HomeActivity home = packages.addHome(HomeCategory.HOME, DERIVATIVE, true, true);
        assertEquals(DERIVATIVE, resolve(CALLER_UID));

        packages.overrides.put(home, ComponentState.DISABLED);

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsUnexportedHomeActivity() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, null));
        packages.addHome(HomeCategory.HOME, DERIVATIVE, false, true);

        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void rejectsInvalidAndUnknownUids() {
        assertNull(resolve(-1));
        assertNull(resolve(0));
        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void acceptsCommonHomeAfterStandardHome() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, null));
        packages.addHome(HomeCategory.COMMON_HOME, DERIVATIVE, true, true);

        assertEquals(DERIVATIVE, resolve(CALLER_UID));
        assertEquals(Arrays.asList(HomeCategory.HOME, HomeCategory.COMMON_HOME), packages.queries);
    }

    @Test
    public void acceptsHomeCcAfterOtherCategories() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, null));
        packages.addHome(HomeCategory.HOME, DERIVATIVE, true, false);
        packages.addHome(HomeCategory.HOME_CC, DERIVATIVE, true, true);

        assertEquals(DERIVATIVE, resolve(CALLER_UID));
        assertEquals(Arrays.asList(HomeCategory.HOME, HomeCategory.COMMON_HOME, HomeCategory.HOME_CC), packages.queries);
    }

    @Test
    public void acceptsOfficialPackageWithoutAHomeQuery() {
        packages.install(ORIGINAL, CALLER_UID, new PackageState(true, null));

        assertEquals(ORIGINAL, resolve(CALLER_UID));
        assertEquals(Collections.emptyList(), packages.queries);
    }

    @Test
    public void officialPackageStillNeedsAnEnabledNonSharedPackageAndUniqueUidMapping() {
        packages.byUid.put(CALLER_UID, new String[]{ORIGINAL});
        assertNull(resolve(CALLER_UID));

        packages.install(ORIGINAL, CALLER_UID, new PackageState(false, null));
        assertNull(resolve(CALLER_UID));

        packages.install(ORIGINAL, CALLER_UID, new PackageState(true, "com.example.shared"));
        assertNull(resolve(CALLER_UID));

        packages.install(ORIGINAL, CALLER_UID, new PackageState(true, null));
        packages.byUid.put(CALLER_UID, new String[]{ORIGINAL, DERIVATIVE});
        assertNull(resolve(CALLER_UID));
        assertEquals(Collections.emptyList(), packages.queries);
    }

    @Test
    public void rejectsNullAndEmptyPackageNames() {
        packages.byUid.put(CALLER_UID, new String[]{null});
        assertNull(resolve(CALLER_UID));
        packages.byUid.put(CALLER_UID, new String[]{""});
        assertNull(resolve(CALLER_UID));
    }

    @Test
    public void honorsDynamicEnableAndDisableForAnActivityDisabledInTheManifest() {
        packages.install(DERIVATIVE, CALLER_UID, new PackageState(true, null));
        HomeActivity home = packages.addHome(HomeCategory.COMMON_HOME, DERIVATIVE, true, false);
        assertNull(resolve(CALLER_UID));

        packages.overrides.put(home, ComponentState.ENABLED);
        assertEquals(DERIVATIVE, resolve(CALLER_UID));

        packages.overrides.put(home, ComponentState.DISABLED);
        assertNull(resolve(CALLER_UID));
    }

    private String resolve(int uid) {
        return HomeHostTrust.resolveTrustedHostPackage(packages, uid);
    }

    private static final class TestPackages implements HomeHostTrust.PackageQuery {
        private final Map<Integer, String[]> byUid = new HashMap<>();
        private final Map<String, PackageState> states = new HashMap<>();
        private final Map<HomeCategory, List<HomeActivity>> homes = new EnumMap<>(HomeCategory.class);
        private final Map<HomeActivity, ComponentState> overrides = new HashMap<>();
        private final List<HomeCategory> queries = new ArrayList<>();

        void install(String packageName, int uid, PackageState state) {
            byUid.put(uid, new String[]{packageName});
            states.put(packageName, state);
        }

        HomeActivity addHome(HomeCategory category, String packageName, boolean exported, boolean enabled) {
            HomeActivity home = new HomeActivity(packageName, packageName + ".HomeActivity", exported, enabled);
            homes.computeIfAbsent(category, ignored -> new ArrayList<>()).add(home);
            return home;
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
        public List<HomeActivity> homeActivities(HomeCategory category) {
            queries.add(category);
            return homes.getOrDefault(category, Collections.emptyList());
        }

        @Override
        public ComponentState componentState(HomeActivity activity) {
            return overrides.getOrDefault(activity, ComponentState.DEFAULT);
        }
    }
}
