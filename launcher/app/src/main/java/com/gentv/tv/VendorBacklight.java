package com.gentv.tv;

import java.lang.reflect.Method;

/** GenTV's worker-thread adapter for the HiMW and MStar APIs documented by Aerial TV (MIT). */
final class VendorBacklight {
    enum Kind {
        HIMW("com.hisilicon.android.tvapi.HitvManager", "getPicture"),
        MSTAR("com.mstar.android.tvapi.common.TvManager", "getPictureManager");

        final String manager, picture;

        Kind(String manager, String picture) {
            this.manager = manager;
            this.picture = picture;
        }
    }

    private final Kind kind;
    private final Object picture;
    private final Method get, set;
    private final int min, max;
    final int initialLevel;

    static Kind forFirmware(String model, String device, int sdk) {
        if (sdk == 28 && "Konka Android TV 9652".equalsIgnoreCase(model) && "kkm7642".equalsIgnoreCase(device)) {
            return Kind.HIMW;
        }
        if (sdk == 23 && "5S09_A3".equalsIgnoreCase(model)) return Kind.MSTAR;
        return null;
    }

    static VendorBacklight open(Kind kind) {
        if (kind == null) return null;
        try {
            return open(kind, Class.forName(kind.manager));
        } catch (Exception | LinkageError unavailable) {
            return null;
        }
    }

    static VendorBacklight open(Kind kind, Class<?> managerClass) {
        try {
            Object manager = managerClass.getMethod("getInstance").invoke(null);
            if (manager == null) return null;
            Object picture = managerClass.getMethod(kind.picture).invoke(manager);
            if (picture == null) return null;
            Class<?> type = picture.getClass();
            Method get = type.getMethod("getBacklight");
            boolean himw = kind == Kind.HIMW;
            int min = himw ? 0 : (Integer) type.getMethod("getBacklightMinValue").invoke(picture);
            int max = himw ? 100 : (Integer) type.getMethod("getBacklightMaxValue").invoke(picture);
            if (max <= min) return null;
            Method set = himw ? type.getMethod("setBacklight", int.class, boolean.class, boolean.class)
                    : type.getMethod("setBacklight", int.class);
            int raw = (Integer) get.invoke(picture);
            if (raw < min || raw > max) return null;
            return new VendorBacklight(kind, picture, get, set, min, max, raw);
        } catch (Exception | LinkageError unavailable) {
            return null;
        }
    }

    private VendorBacklight(Kind kind, Object picture, Method get, Method set, int min, int max, int raw) {
        this.kind = kind;
        this.picture = picture;
        this.get = get;
        this.set = set;
        this.min = min;
        this.max = max;
        initialLevel = Math.max(1, percent(raw));
    }

    private int percent(int raw) {
        return (int) Math.round((raw - (double) min) * 100 / (max - (double) min));
    }

    boolean write(int level) {
        if (level < 1 || level > 100) return false;
        try {
            if (kind == Kind.HIMW) {
                if (!Integer.valueOf(0).equals(set.invoke(picture, level, true, true))) return false;
            } else {
                // The setter takes percent even though the getter returns a raw firmware value.
                set.invoke(picture, level);
            }
            int raw = (Integer) get.invoke(picture);
            if (raw < min || raw > max) return false;
            long quantized = min + Math.round((max - (double) min) * level / 100);
            return percent(raw) == level || raw == quantized;
        } catch (Exception | LinkageError unavailable) {
            return false;
        }
    }
}
