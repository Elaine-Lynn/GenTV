package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The Home tiles' shape, corner radius and spacing, chosen in Launcher settings. A banner tile is the 16:9 card with
 * the app's TV banner; a square or a circle tile shows the app's own icon instead. Read once when Home is built
 * (MainActivity.onCreate), so every tile, the focus glass, the dock band and the folder tiles agree.
 */
final class TileStyle {
    static final String SHAPE_KEY = "tile_shape";
    static final String CORNER_KEY = "tile_corner_dp";
    static final String SPACING_KEY = "tile_spacing";

    static final int BANNER = 0, SQUARE = 1, CIRCLE = 2;
    /** The corner radii Launcher settings offers, in dp at the design width. */
    static final int[] CORNERS_DP = {0, 16, 22, 30, 40};
    static final int DEFAULT_CORNER_DP = 16;
    /** A square or circle tile's side, as a share of the banner tile's width in the same column. */
    static final float ICON_SIDE = 0.70f;
    /** Spacing between tiles: 4 is the full column spacing Home has always had, 1 the closest. */
    static final int MIN_SPACING = 1, MAX_SPACING = 4;
    /** The closest spacing, as a share of the tile's width: room for a focused tile's zoom (FOCUS_SCALE) and its glass. */
    static final float CLOSEST_GAP = 0.08f;

    private static volatile int shape = BANNER;
    private static volatile int cornerDp = DEFAULT_CORNER_DP;
    private static volatile int spacing = MAX_SPACING;

    private TileStyle() { }

    static void load(Context ctx) {
        SharedPreferences choices = ctx.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        set(choices.getInt(SHAPE_KEY, BANNER), choices.getInt(CORNER_KEY, DEFAULT_CORNER_DP));
        setSpacing(choices.getInt(SPACING_KEY, MAX_SPACING));
    }

    static void setSpacing(int level) { spacing = validSpacing(level) ? level : MAX_SPACING; }

    static boolean validSpacing(int level) { return level >= MIN_SPACING && level <= MAX_SPACING; }

    static int spacing() { return spacing; }

    /**
     * The gap between two tiles for this spacing. The tiles keep their size: level 4 is the gap the columns leave
     * across the whole width; level 1 the closest a focused tile's zoom allows; 2 and 3 evenly between.
     */
    static float gapPx(int level, int fullInnerPx, int columns, int cardWidthPx) {
        if (columns <= 0) return 0f;
        float full = fullInnerPx / (float) columns - cardWidthPx;
        if (level >= MAX_SPACING || full <= 0f) return Math.max(0f, full);
        float closest = Math.min(full, cardWidthPx * CLOSEST_GAP);
        return closest + (full - closest) * (Math.max(MIN_SPACING, level) - MIN_SPACING) / (MAX_SPACING - MIN_SPACING);
    }

    /** How much narrower the grid is on each side for this spacing, so its columns sit closer and centred. */
    static int sideInsetPx(int level, int fullInnerPx, int columns, int cardWidthPx) {
        if (columns <= 0) return 0;
        float row = columns * (cardWidthPx + gapPx(level, fullInnerPx, columns, cardWidthPx));
        return Math.max(0, Math.round((fullInnerPx - row) / 2f));
    }

    /** Unknown values (an older or newer launcher's) fall back to the banner tile and the default radius. */
    static void set(int shape, int cornerDp) {
        TileStyle.shape = validShape(shape) ? shape : BANNER;
        TileStyle.cornerDp = validCorner(cornerDp) ? cornerDp : DEFAULT_CORNER_DP;
    }

    static boolean validShape(int shape) { return shape == BANNER || shape == SQUARE || shape == CIRCLE; }

    static boolean validCorner(int dp) {
        for (int option : CORNERS_DP) if (option == dp) return true;
        return false;
    }

    static int shape() { return shape; }

    static int cornerDp() { return cornerDp; }

    /** Square and circle tiles show the app's own icon rather than its TV banner. */
    static boolean icons() { return shape != BANNER; }

    /** A tile's height for its column's banner width. */
    static float heightRatio(int shape) {
        return shape == BANNER ? AppAdapter.DESIGN_H_DP / AppAdapter.DESIGN_W_DP : ICON_SIDE;
    }

    static float heightRatio() { return heightRatio(shape); }

    /** The card's width at the design width: the banner's, or the square's side. */
    static float designCardWidthDp(int shape) {
        return shape == BANNER ? AppAdapter.DESIGN_W_DP : AppAdapter.DESIGN_W_DP * ICON_SIDE;
    }

    /**
     * Corner radius of a card this wide: half of it for a circle, otherwise the chosen radius at the design width,
     * proportionally less on a smaller card so every size keeps the same shape.
     */
    static float radiusPx(int shape, int cornerDp, int cardWidthPx, float density) {
        if (shape == CIRCLE) return cardWidthPx / 2f;
        return cornerDp * density * Math.min(1f, cardWidthPx / (designCardWidthDp(shape) * density));
    }

    static float radiusPx(int cardWidthPx, float density) { return radiusPx(shape, cornerDp, cardWidthPx, density); }
}
