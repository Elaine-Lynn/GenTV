package com.gentv.tv;

/** Change only this helper, retaining other applications' accessibility entries. */
final class DesktopGuardServices {
    static String merge(String current, String pkg, String cls, boolean include) {
        StringBuilder result = new StringBuilder();
        String own = pkg + "/" + cls;
        if (current != null && !current.equals("null")) for (String entry : current.split(":")) {
            if (entry.isEmpty() || own.equals(canonical(entry))) continue;
            if (result.length() > 0) result.append(':');result.append(entry);
        }
        if (include) {
            if (result.length() > 0) result.append(':');
            result.append(pkg).append('/').append(cls.startsWith(pkg + ".") ? cls.substring(pkg.length()) : cls);
        }
        return result.toString();
    }

    private static String canonical(String entry) {
        int slash = entry.indexOf('/');
        if (slash < 1 || slash == entry.length() - 1) return entry;
        String pkg = entry.substring(0, slash), cls = entry.substring(slash + 1);
        return pkg + "/" + (cls.startsWith(".") ? pkg + cls : cls);
    }
}
