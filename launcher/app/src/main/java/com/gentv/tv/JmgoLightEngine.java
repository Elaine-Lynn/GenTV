package com.gentv.tv;

import android.content.Context;

import java.lang.reflect.Method;

/** The JMGO/VIMGO firmware calls and ten brightness levels documented in Aerial TV PR #1898. */
final class JmgoLightEngine {
    private static final String MANAGER = "com.jmgo.middleware.projector.JmGODlpManager";
    private static final int LIGHT_LEVEL = 512;

    private final Object projector;
    private final Method get;
    private final Method set;

    static boolean present() {
        try {
            Class.forName(MANAGER, false, JmgoLightEngine.class.getClassLoader());
            return true;
        } catch (Exception | LinkageError unavailable) {
            return false;
        }
    }

    static JmgoLightEngine open(Context context) {
        try {
            return new JmgoLightEngine(context);
        } catch (Exception | LinkageError unavailable) {
            return null;
        }
    }

    private JmgoLightEngine(Context context) throws Exception {
        Class<?> type = Class.forName(MANAGER);
        projector = type.getMethod("getInstance", Context.class).invoke(null, context);
        get = type.getMethod("get", int.class);
        set = type.getMethod("set", int.class, int.class);
    }

    Integer level() {
        if (projector == null) return null;
        try {
            Object result = get.invoke(projector, LIGHT_LEVEL);
            if (!(result instanceof Integer)) return null;
            int nativeLevel = (Integer) result;
            return nativeLevel >= 0 && nativeLevel <= 100 ? Math.min(9, Math.round(nativeLevel / 11f)) : null;
        } catch (Exception | LinkageError unavailable) {
            return null;
        }
    }

    boolean set(int level) {
        try {
            set.invoke(projector, LIGHT_LEVEL, level == 9 ? 100 : level * 11);
            return Integer.valueOf(level).equals(level());
        } catch (Exception | LinkageError unavailable) {
            return false;
        }
    }
}
