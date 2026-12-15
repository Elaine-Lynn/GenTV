package com.gentv.tv;

/**
 * The four flip clock designs. Lengths are in units of a hundredth of the width of a 16:9 stage, colours are ARGB.
 * The design is final: these numbers come from its tokens and style sheet and are not to be tuned here.
 */
enum FlipClockStyle {
    GRAPHITE("graphite", 2, 39.4f, 29f, 2.48f, .26f, 0xFF030304, 34.4f, 23.75f, 0xFFF6F6F5, 0xFFE1E1E2, 123, 10f, 510f),
    GLACIER("glacier", 2, 36.4f, 28f, 3.1f, .16f, 0x88132550, 31.1f, 22.4f, 0xFFFFFFFF, 0xFFEFF7FF, 116, 0f, 510f),
    PORCELAIN("porcelain", 4, 17.2f, 24f, 1.45f, .22f, 0xFF292822, 13.85f, 20.25f, 0xFF282824, 0xFF1E1E1A, 122, 8f, 510f),
    /** Card and digit sizes are per card, from the photograph: see FlipClockScene. */
    MORNING("morning", 2, 0f, 0f, .78f, .144f, 0xFF241910, 0f, 0f, 0xFF4A4239, 0xFF51483E, 116, 1.5f, 108f);

    static final String STYLE_KEY = "flip_clock_style";
    static final String BRIGHTNESS_KEY = "flip_clock_brightness";
    /** Opacity of the black laid over the whole screen at each brightness step, brightest first. */
    private static final float[] DIM = {0f, .31f, .60f, .80f};
    static final int BRIGHTNESS_STEPS = DIM.length;

    final String key;
    final int cards;
    final float width, height, radius, seam;
    final int cut;
    final float digitsWidth, digitsHeight;
    final int upperInk, lowerInk;
    /** Distance between two digits, and the outline drawn around them, in the digits' own view box. */
    final int spacing;
    final float stroke;
    final float perspective;

    FlipClockStyle(String key, int cards, float width, float height, float radius, float seam, int cut,
            float digitsWidth, float digitsHeight, int upperInk, int lowerInk, int spacing, float stroke, float perspective) {
        this.key = key;
        this.cards = cards;
        this.width = width;
        this.height = height;
        this.radius = radius;
        this.seam = seam;
        this.cut = cut;
        this.digitsWidth = digitsWidth;
        this.digitsHeight = digitsHeight;
        this.upperInk = upperInk;
        this.lowerInk = lowerInk;
        this.spacing = spacing;
        this.stroke = stroke;
        this.perspective = perspective;
    }

    /** Graphite unless another style was chosen. */
    static FlipClockStyle of(String key) {
        for (FlipClockStyle style : values()) if (style.key.equals(key)) return style;
        return GRAPHITE;
    }

    static int brightness(int step) { return step >= 0 && step < DIM.length ? step : 0; }
    static float dim(int step) { return DIM[brightness(step)]; }
}
