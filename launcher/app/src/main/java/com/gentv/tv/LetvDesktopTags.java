package com.gentv.tv;

/** EUI X3-50's source app crashes when its desktop tag array is null or contains null. */
final class LetvDesktopTags {
    private LetvDesktopTags() {}

    static void prime(Class<?> managerClass) throws NoSuchMethodException, IllegalAccessException,
            java.lang.reflect.InvocationTargetException {
        Object manager = managerClass.getMethod("get").invoke(null);
        managerClass.getMethod("setEnabledDesktopTags", String[].class)
                .invoke(manager, (Object) new String[]{"signal"});
        Object value = managerClass.getMethod("getEnabledDesktopTags").invoke(manager);
        if (!(value instanceof String[]) || ((String[]) value).length != 1
                || !"signal".equals(((String[]) value)[0])) {
            throw new IllegalStateException("LeTV desktop tags read-back mismatch");
        }
    }
}
