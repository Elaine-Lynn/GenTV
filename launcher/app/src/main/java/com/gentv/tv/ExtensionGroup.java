package com.gentv.tv;

/** The tabs of Gen Extensions. Which app belongs under which tab is the catalogue's decision. */
enum ExtensionGroup {
    ALL("", R.string.ext_all, R.drawable.ic_qs_extensions),
    VIDEO("entertainment", R.string.ext_video, R.drawable.ic_qs_startup),
    LIBRARY("home-media", R.string.ext_library, R.drawable.ic_qs_home),
    TOOLS("tools", R.string.ext_tools, R.drawable.ic_qs_sliders),
    UPDATES("", R.string.ext_tab_updates, R.drawable.ic_qs_update),
    MINE("", R.string.ext_tab_mine, R.drawable.ic_share_code_downloaded);

    /** The catalogue's {@code category}; empty for tabs that are not a category. */
    final String category;
    final int label, icon;

    ExtensionGroup(String category, int label, int icon) {
        this.category = category;
        this.label = label;
        this.icon = icon;
    }

    /** An app without a category, or with one this version does not know, is listed under ALL only. */
    static ExtensionGroup forCategory(String category) {
        for (ExtensionGroup group : values()) {
            if (!group.category.isEmpty() && group.category.equals(category)) return group;
        }
        return ALL;
    }
}
