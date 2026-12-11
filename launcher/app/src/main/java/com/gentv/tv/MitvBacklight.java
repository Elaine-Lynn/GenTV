package com.gentv.tv;

import android.content.Context;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;

/** Xiaomi panel backlight and reversible probe based on Aerial TV's MitvPanel (MIT). */
final class MitvBacklight {
    private static final String SETTING = "backLightForNormal";
    private static final String TV_SERVICE = "mitv.internal.ITvService";
    private static final String PANEL = "mitv.impl.tv.ITvSettingManager";
    private static IBinder verifiedPanel;
    private static int lastAccessorySlot = 80;

    private MitvBacklight() {}

    static boolean candidate(Context context) {
        if (!"xiaomi".equalsIgnoreCase(Build.MANUFACTURER) || "MiTV-MFTP0".equalsIgnoreCase(Build.MODEL)) return false;
        try {
            return Settings.System.getString(context.getContentResolver(), SETTING) != null;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** Used only on the display worker, and only after the user opens the display control. */
    static Integer level() {
        IBinder panel = panel();
        if (panel == null) return null;
        Integer before = readSettled(panel);
        if (before == null) return null;
        if (panel.equals(verifiedPanel)) return before;
        int step = before >= 50 ? -1 : 1;
        if (!step(panel, step)) return null;
        Integer moved = readSettled(panel);
        Integer restored = moved;
        if (moved == null || moved.intValue() != before.intValue()) {
            int reverse = moved != null && Math.abs(moved - before) <= 3 ? before - moved : -step;
            if (!step(panel, reverse)) return null;
            restored = readSettled(panel);
        }
        if (!probeMatches(before, step, moved, restored)) return null;
        verifiedPanel = panel;
        return restored;
    }

    static boolean probeMatches(int before, int step, Integer moved, Integer restored) {
        return moved != null && restored != null && (moved - before) * step > 0
                && Math.abs(moved - (before + step)) <= 2 && Math.abs(restored - before) <= 2;
    }

    static boolean set(int target) {
        IBinder panel = verifiedPanel;
        if (panel == null || !panel.isBinderAlive()) return false;
        Integer before = readSettled(panel);
        if (before == null) return false;
        int delta = Math.max(1, Math.min(target, 100)) - before;
        if (delta == 0) return true;
        if (!step(panel, delta)) return false;
        Integer after = readSettled(panel);
        return after != null && (after - before) * delta > 0 && Math.abs(after - (before + delta)) <= 2;
    }

    private static Integer readSettled(IBinder panel) {
        Integer previous = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            SystemClock.sleep(35);
            Integer value = FirmwareBinder.transact(panel, PANEL, 43, null, Parcel::readInt);
            if (value == null || value < 1 || value > 100) return null;
            if (value.equals(previous)) return value;
            previous = value;
        }
        return previous;
    }

    private static boolean step(IBinder panel, int delta) {
        return Boolean.TRUE.equals(FirmwareBinder.transact(panel, PANEL, 42, data -> data.writeInt(delta), reply -> true));
    }

    private static IBinder panel() {
        if (verifiedPanel != null && verifiedPanel.isBinderAlive()) return verifiedPanel;
        try {
            String characteristics = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class)
                    .invoke(null, "ro.build.characteristics");
            if (characteristics == null || characteristics.contains("stb") || characteristics.contains("mbx")) return null;
            Object service = Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                    .invoke(null, "TvService");
            if (!(service instanceof IBinder)) return null;
            IBinder target = (IBinder) service;
            if (!TV_SERVICE.equals(target.getInterfaceDescriptor())) return null;
            IBinder panel = accessory(target, lastAccessorySlot);
            if (panel != null) return panel;
            int alternate = lastAccessorySlot == 80 ? 81 : 80;
            panel = accessory(target, alternate);
            if (panel != null) lastAccessorySlot = alternate;
            return panel;
        } catch (Exception | LinkageError unavailable) {
            return null;
        }
    }

    private static IBinder accessory(IBinder target, int slot) throws RemoteException {
        IBinder result = FirmwareBinder.transact(target, TV_SERVICE, slot,
                data -> data.writeString("TvSettingService"), Parcel::readStrongBinder);
        return result != null && PANEL.equals(result.getInterfaceDescriptor()) ? result : null;
    }
}
