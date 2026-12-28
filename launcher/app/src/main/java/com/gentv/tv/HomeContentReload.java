package com.gentv.tv;

/**
 * Whether the extension content on screen stays through a reload of Home's tiles. Other apps are installed and
 * updated in the background all the time, and each one reloads the tiles; that alone must not take the content, or
 * the focus inside it, away from the owner. Anything unclear ends the content, as every reload used to.
 */
final class HomeContentReload {
    private HomeContentReload() { }

    /**
     * A package was added, removed or changed. The content stays only when that package is not the app showing
     * it: its own update or removal can change its signer, service or pictures, so that session ends.
     *
     * @param sourceKey the content's app tile (a flattened component), or null when nothing is shown
     * @param changedPackage the package the broadcast names, or null when it names none
     */
    static boolean survivesPackage(String sourceKey, String changedPackage) {
        if (sourceKey == null || changedPackage == null || changedPackage.isEmpty()) return false;
        int slash = sourceKey.indexOf('/');
        return slash > 0 && !sourceKey.substring(0, slash).equals(changedPackage);
    }

    /** The same for a broadcast about several packages at once; null or empty when it names none. */
    static boolean survivesPackages(String sourceKey, String[] changedPackages) {
        if (changedPackages == null || changedPackages.length == 0) return false;
        for (String changed : changedPackages) if (!survivesPackage(sourceKey, changed)) return false;
        return true;
    }

    /**
     * The tiles were rebuilt. The content stays only while its app still has a tile in the first row, the row
     * whose focus shows it.
     *
     * @param position the tile's position after the rebuild, or -1 when the app has no tile any more
     */
    static boolean survivesTiles(String sourceKey, int position, int columns, boolean singleRow) {
        return sourceKey != null && position >= 0 && (singleRow || position < columns);
    }
}
