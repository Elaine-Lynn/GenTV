package com.gentv.tv;

import org.junit.Before;
import org.junit.Test;

import static com.gentv.tv.VendorBacklight.Kind.*;
import static org.junit.Assert.*;

public class VendorBacklightTest {
    @Before public void resetFirmware() {
        HiManager.picture = new HiPicture();
        MStarManager.picture = new MStarPicture();
    }

    @Test public void onlyConfirmedModelsSelectTheirOwnBackend() {
        assertEquals(HIMW, VendorBacklight.forFirmware("Konka Android TV 9652", "kkm7642", 28));
        assertNull(VendorBacklight.forFirmware("Konka Android TV 9652", "other", 28));
        assertEquals(MSTAR, VendorBacklight.forFirmware("5S09_A3", "maserati", 23));
        assertNull(VendorBacklight.forFirmware("6S58_K6S", "maserati", 23));
        assertNull(VendorBacklight.forFirmware("5S09_A3", "maserati", 24));
    }

    @Test public void hiMwNeedsSuccessfulResultAndReadback() {
        VendorBacklight backend = VendorBacklight.open(HIMW, HiManager.class);
        assertNotNull(backend);
        assertEquals(50, backend.initialLevel);
        assertTrue(backend.write(63));
        assertTrue(HiManager.picture.writeDb);
        assertTrue(HiManager.picture.execute);
        HiManager.picture.result = 1;
        assertFalse(backend.write(64));
        HiManager.picture.result = 0;
        HiManager.picture.ignoreWrite = true;
        assertFalse(backend.write(69));
    }

    @Test public void mStarWritesPercentAndNormalizesRawReadback() {
        VendorBacklight backend = VendorBacklight.open(MSTAR, MStarManager.class);
        assertNotNull(backend);
        assertEquals(40, backend.initialLevel);
        assertTrue(backend.write(75));
        assertEquals(75, MStarManager.picture.lastPercent);
        assertEquals(349, MStarManager.picture.raw);
        assertFalse(backend.write(0));
        assertFalse(backend.write(101));
        MStarManager.picture.failWrite = true;
        assertFalse(backend.write(80));
    }

    @Test public void unavailableApiOrInvalidProbeDoesNotOfferSlider() {
        assertNull(VendorBacklight.open(HIMW, Object.class));
        MStarManager.picture.max = 199;
        assertNull(VendorBacklight.open(MSTAR, MStarManager.class));
        MStarManager.picture.max = 399;
        MStarManager.picture.raw = 400;
        assertNull(VendorBacklight.open(MSTAR, MStarManager.class));
        HiManager.picture = null;
        assertNull(VendorBacklight.open(HIMW, HiManager.class));
    }

    @Test public void skyIpcWinsBeforeReflectionAndUnavailablePanelsFallThrough() {
        DisplayBacklight.Panel skyIpc = new DisplayBacklight.Panel(1, 100, 51, level -> true);
        DisplayBacklight.Panel vendor = new DisplayBacklight.Panel(1, 100, 40, level -> true);
        assertSame(skyIpc, DisplayBacklight.preferTianci(() -> skyIpc, () -> { throw new AssertionError(); }));
        assertSame(vendor, DisplayBacklight.preferTianci(() -> null, () -> vendor));
        assertNull(DisplayBacklight.preferTianci(() -> null, () -> null));
    }

    public static class HiManager {
        static HiPicture picture;
        public static HiManager getInstance() { return new HiManager(); }
        public HiPicture getPicture() { return picture; }
    }

    public static class HiPicture {
        int raw = 50, result;
        boolean writeDb, execute, ignoreWrite;
        public int getBacklight() { return raw; }
        public int setBacklight(int level, boolean writeDb, boolean execute) {
            this.writeDb = writeDb;
            this.execute = execute;
            if (!ignoreWrite) raw = level;
            return result;
        }
    }

    public static class MStarManager {
        static MStarPicture picture;
        public static MStarManager getInstance() { return new MStarManager(); }
        public MStarPicture getPictureManager() { return picture; }
    }

    public static class MStarPicture {
        int raw = 279, max = 399, lastPercent;
        boolean failWrite;
        public int getBacklightMinValue() { return 199; }
        public int getBacklightMaxValue() { return max; }
        public int getBacklight() { return raw; }
        public void setBacklight(int level) {
            if (failWrite) throw new SecurityException();
            lastPercent = level;
            raw = 199 + Math.round((max - 199) * level / 100f);
        }
    }
}
