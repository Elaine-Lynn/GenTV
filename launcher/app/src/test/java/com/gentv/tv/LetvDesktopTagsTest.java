package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;
import java.lang.reflect.InvocationTargetException;

public class LetvDesktopTagsTest {
    public static class Manager {
        static final Manager INSTANCE = new Manager();
        static String[] tags;
        public static Manager get() { return INSTANCE; }
        public void setEnabledDesktopTags(String[] value) { tags = value; }
        public String[] getEnabledDesktopTags() { return tags; }
    }
    public static class RewritingManager extends Manager {
        public static RewritingManager get() { return new RewritingManager(); }
        @Override public String[] getEnabledDesktopTags() { return new String[]{null}; }
    }

    public static class RestrictedManager extends Manager {
        public static RestrictedManager get() { return new RestrictedManager(); }
        @Override public void setEnabledDesktopTags(String[] value) {
            throw new SecurityException("WRITE_SETTINGS");
        }
    }

    @Test public void initializesNullTagsBeforeSourceActivityCanReadThem() throws Exception {
        Manager.tags = null;
        LetvDesktopTags.prime(Manager.class);
        assertArrayEquals(new String[]{"signal"}, Manager.tags);
    }
    @Test public void removesNullSlotsAndIsSafeToRepeat() throws Exception {
        Manager.tags = new String[]{"signal", null};
        LetvDesktopTags.prime(Manager.class);
        LetvDesktopTags.prime(Manager.class);
        assertArrayEquals(new String[]{"signal"}, Manager.tags);
    }
    @Test(expected = IllegalStateException.class) public void detectsFirmwareOverwritingTheTags() throws Exception {
        LetvDesktopTags.prime(RewritingManager.class);
    }
    @Test(expected = NoSuchMethodException.class) public void missingVendorApiCanBeHandledByCaller() throws Exception {
        LetvDesktopTags.prime(Object.class);
    }

    @Test public void deniedVendorSettingsWriteReachesCallerAsReflectionFailure() throws Exception {
        try {
            LetvDesktopTags.prime(RestrictedManager.class);
            fail("Expected the vendor settings write to be denied");
        } catch (InvocationTargetException denied) {
            assertTrue(denied.getCause() instanceof SecurityException);
        }
    }
}
