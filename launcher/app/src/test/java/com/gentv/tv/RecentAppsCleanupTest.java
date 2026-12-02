package com.gentv.tv;

import android.content.pm.ApplicationInfo;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

public class RecentAppsCleanupTest {
    @Test public void readsOnlyRecentTaskHeadersAndDeduplicatesPackages() {
        String dump = "ACTIVITY MANAGER RECENT TASKS\n"
                + "  * Recent #0: Task{a #42 type=standard A=com.example.video U=0 visible=false}\n"
                + "    baseIntent=Intent { cmp=com.other.nested/.Main }\n"
                + "  * Recent #1: TaskRecord{b #41 A=com.example.music U=0 sz=1}\n"
                + "  * Recent #2: TaskRecord{c #40 A=com.example.video U=0 sz=1}\n"
                + "  * Recent #3: TaskRecord{d #39 A=bad;command U=0 sz=1}\n";
        assertEquals(Arrays.asList("com.example.video", "com.example.music"),
                RecentAppsCleanup.packages(dump));
    }

    @Test public void understandsOldAndNewProcessLists() {
        String old = "USER PID PPID VSIZE RSS WCHAN PC NAME\n"
                + "u0_a1 123 1 200 50 ffffffff 0 com.example.video\n"
                + "u0_a2 124 1 200 50 ffffffff 0 com.example.music:service\n";
        String current = "USER PID NAME\nu0_a3 125 com.example.other\n";
        assertEquals(new HashSet<>(Arrays.asList("com.example.video", "com.example.music")),
                RecentAppsCleanup.runningPackages(old));
        assertEquals(Collections.singleton("com.example.other"), RecentAppsCleanup.runningPackages(current));
    }

    @Test public void refusesHomeServicesSystemAndMalformedPackages() {
        Set<String> homes = Collections.singleton("com.vendor.home");
        Set<String> protectedApps = Collections.singleton("com.example.keyboard");
        assertTrue(RecentAppsCleanup.canClose("com.example.video", "com.gentv.tv", 0, homes, protectedApps));
        assertFalse(RecentAppsCleanup.canClose("com.gentv.tv", "com.gentv.tv", 0, homes, protectedApps));
        assertFalse(RecentAppsCleanup.canClose("com.vendor.home", "com.gentv.tv", 0, homes, protectedApps));
        assertFalse(RecentAppsCleanup.canClose("com.example.keyboard", "com.gentv.tv", 0, homes, protectedApps));
        assertFalse(RecentAppsCleanup.canClose("com.vendor.settings", "com.gentv.tv",
                ApplicationInfo.FLAG_SYSTEM, homes, protectedApps));
        assertFalse(RecentAppsCleanup.canClose("com.example;rm", "com.gentv.tv", 0, homes, protectedApps));
    }
}
