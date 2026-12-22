package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * GHCP 1 optional capability {@code layout}, level 1: a bounded tree of host-drawn primitives.
 *
 * Plain data only. Unknown properties are ignored, unknown enumeration strings fall back to the default and
 * out-of-range numbers are clamped; a known property of the wrong JSON type rejects the snapshot.
 */
final class HomeLayoutModel {
    /** The highest layout level this host draws. Sent as {@code layout} in REQUEST. */
    static final int LEVEL = 1;
    static final int MAX_NODES = 96, MAX_DEPTH = 8, MAX_FOCUSABLE = 24, MAX_IMAGES = 16, MAX_SCROLLS = 2;
    static final int BOX = 0, ROW = 1, COLUMN = 2, SCROLL = 3, TEXT = 4, IMAGE = 5, PROGRESS = 6;
    /** Sizes: a non-negative dp value, or one of these. */
    static final float FILL = -1, WRAP = -2;
    static final int START = 0, CENTER = 1, END = 2;
    static final int LIGHT = 0, REGULAR = 1, MEDIUM = 2, BOLD = 3;
    /** Host colours behind {@code @text}, {@code @textSecondary} and {@code @textMuted}. */
    static final int TEXT_COLOR = 0xFCFFFFFF, TEXT_SECONDARY = 0xC4DCE9F8, TEXT_MUTED = 0x8CFFFFFF;
    static final int RING_COLOR = 0xE0FFFFFF, MIN_RING_ALPHA = 0xB3;
    static final int NO_SURFACE = 0, SURFACE = 1, SURFACE_MEDIA = 2;

    /** A solid colour, a two- or three-stop gradient, or one of the host's glass surfaces. */
    static final class Fill {
        final int surface;
        final int[] colors;
        /** Multiples of 45: 0 start to end, 90 bottom to top, 270 top to bottom. */
        final int angle;
        Fill(int surface, int[] colors, int angle) { this.surface = surface; this.colors = colors; this.angle = angle; }
    }

    static final class Node {
        int type;
        String id = "";
        float width = WRAP, height = WRAP, weight, aspect;
        float[] margin = new float[4], padding = new float[4];
        int alignX = START, alignY = START;
        Fill background;
        float radius, borderWidth, opacity = 1, gap;
        int borderColor, justify = START;
        // text
        String text = "";
        float size = 14, letterSpacing, lineSpacing = 1;
        int fontWeight = REGULAR, color = TEXT_COLOR, maxLines = 1, textAlign = START;
        boolean shadow = true;
        // image
        String src = "";
        boolean contain, alpha, tinted;
        int tint;
        // progress
        float value;
        int progressColor = 0xFFFFFFFF, trackColor = 0x3DFFFFFF;
        // action
        String activity = "", actionId = "", label = "";
        float focusScale = 1.04f;
        Fill focusBackground;
        int ringColor = RING_COLOR;
        List<Node> children = Collections.emptyList();

        boolean focusable() { return !activity.isEmpty(); }
        boolean container() { return type <= SCROLL; }
    }

    final int level;
    /** Null when the root is of a type this host does not know and has no fallback. */
    final Node root;
    final String initialFocus;
    /** Focusable nodes in document order. */
    final List<Node> actions;

    private HomeLayoutModel(int level, Node root, String initialFocus, List<Node> actions) {
        this.level = level; this.root = root; this.initialFocus = initialFocus;
        this.actions = Collections.unmodifiableList(actions);
    }

    /** Nothing to draw: the host treats it like an empty item list. */
    boolean isEmpty() { return root == null || !visible(root); }

    private static boolean visible(Node node) {
        if (!node.container()) return true;
        if (node.background != null) return true;
        for (Node child : node.children) if (visible(child)) return true;
        return false;
    }

    Node action(String id) {
        if (id != null) for (Node node : actions) if (node.id.equals(id)) return node;
        return null;
    }

    Node action(String activity, String actionId) {
        for (Node node : actions) if (node.activity.equals(activity) && node.actionId.equals(actionId)) return node;
        return null;
    }

    static HomeLayoutModel parse(JSONObject layout) throws JSONException {
        int level = HomeContentModel.integer(layout, "level", 1, LEVEL);
        Object rawRoot = layout.opt("root");
        if (!(rawRoot instanceof JSONObject)) throw new JSONException("layout root");
        Parser parser = new Parser();
        Node root = parser.node((JSONObject) rawRoot, -1, 1, false, false);
        String initial = HomeContentModel.text(layout, "initialFocus", 40, false);
        return new HomeLayoutModel(level, root, initial, parser.actions);
    }

    private static final class Parser {
        final Set<String> ids = new HashSet<>();
        final List<Node> actions = new ArrayList<>();
        int nodes, images, scrolls;

        /** Returns null for a node of an unknown type without a usable {@code fallback}. */
        Node node(JSONObject json, int parentType, int depth, boolean inAction, boolean inScroll) throws JSONException {
            if (depth > MAX_DEPTH) throw new JSONException("layout depth");
            Object rawType = json.opt("type");
            if (!(rawType instanceof String)) throw new JSONException("node type");
            int type = type((String) rawType);
            if (type < 0) {
                Object fallback = json.opt("fallback");
                if (fallback == null) return null;
                if (!(fallback instanceof JSONObject)) throw new JSONException("fallback");
                return node((JSONObject) fallback, parentType, depth, inAction, inScroll);
            }
            if (++nodes > MAX_NODES) throw new JSONException("layout nodes");
            Node node = new Node();
            node.type = type;
            node.id = HomeContentModel.text(json, "id", 40, false);
            if (!node.id.isEmpty() && !ids.add(node.id)) throw new JSONException("duplicate node");
            node.width = size(json, "width");
            node.height = size(json, "height");
            node.weight = number(json, "weight", 0, 100, 0);
            node.aspect = json.has("aspect") ? number(json, "aspect", 0.2f, 5, 0) : 0;
            node.margin = edges(json, "margin");
            node.padding = edges(json, "padding");
            node.alignX = choice(json, "alignX", START, "start", "center", "end");
            node.alignY = choice(json, "alignY", START, "top", "center", "bottom");
            node.background = fill(json, "background", true);
            node.radius = number(json, "radius", 0, 64, 0);
            node.opacity = number(json, "opacity", 0, 1, 1);
            Object border = json.opt("border");
            if (border != null) {
                if (!(border instanceof JSONObject)) throw new JSONException("border");
                node.borderWidth = number((JSONObject) border, "width", 0, 4, 0);
                node.borderColor = color((JSONObject) border, "color", 0x33FFFFFF, false);
            }
            if (type == ROW || type == COLUMN) {
                node.gap = number(json, "gap", 0, 200, 0);
                node.justify = choice(json, "justify", START, "start", "center", "end");
            } else if (type == TEXT) {
                if (!json.has("text")) throw new JSONException("text");
                node.text = HomeContentModel.text(json, "text", 200, false);
                node.size = number(json, "size", 10, 96, 14);
                node.fontWeight = choice(json, "fontWeight", REGULAR, "light", "regular", "medium", "bold");
                node.color = color(json, "color", TEXT_COLOR, true);
                node.maxLines = Math.round(number(json, "maxLines", 1, 6, 1));
                node.textAlign = choice(json, "textAlign", START, "start", "center", "end");
                node.letterSpacing = number(json, "letterSpacing", -0.05f, 0.5f, 0);
                node.lineSpacing = number(json, "lineSpacing", 0.8f, 2, 1);
                node.shadow = flag(json, "shadow", true);
            } else if (type == IMAGE) {
                if (++images > MAX_IMAGES) throw new JSONException("layout images");
                node.src = HomeContentModel.image(json, "src");
                if (node.src.isEmpty()) throw new JSONException("src");
                node.contain = choice(json, "fit", 0, "cover", "contain") == 1;
                node.alpha = flag(json, "alpha", false);
                if (json.has("tint")) { node.tinted = true; node.tint = color(json, "tint", 0xFFFFFFFF, false); }
                // The root always fills the canvas, whatever sizes it carries.
                boolean wide = depth == 1 || node.width != WRAP || parentType == ROW && node.weight > 0;
                boolean tall = depth == 1 || node.height != WRAP || parentType == COLUMN && node.weight > 0;
                // The size must be known before the picture arrives, so a late image never moves its neighbours.
                if (node.aspect > 0 ? !wide && !tall : !wide || !tall) throw new JSONException("image size");
            } else if (type == PROGRESS) {
                if (!json.has("value")) throw new JSONException("value");
                node.value = number(json, "value", 0, 1, 0);
                node.progressColor = color(json, "color", 0xFFFFFFFF, false);
                node.trackColor = color(json, "trackColor", 0x3DFFFFFF, false);
            } else if (type == SCROLL) {
                if (inScroll) throw new JSONException("nested scroll");
                if (++scrolls > MAX_SCROLLS) throw new JSONException("layout scrolls");
            }
            Object action = json.opt("action");
            if (action != null) {
                if (!(action instanceof JSONObject) || type == SCROLL || type == PROGRESS) throw new JSONException("action");
                if (inAction) throw new JSONException("nested action");
                node.activity = HomeContentModel.text((JSONObject) action, "activity", 240, true);
                node.actionId = HomeContentModel.text((JSONObject) action, "actionId", 80, false);
                node.label = HomeContentModel.text(json, "label", 120, true);
                if (node.id.isEmpty()) throw new JSONException("action id");
                Object focus = json.opt("focus");
                if (focus != null) {
                    if (!(focus instanceof JSONObject)) throw new JSONException("focus");
                    JSONObject f = (JSONObject) focus;
                    node.focusScale = number(f, "scale", 1, 1.08f, 1.04f);
                    node.focusBackground = fill(f, "background", false);
                    int ring = color(f, "ring", RING_COLOR, false);
                    // The ring is the host's promise that focus is always visible.
                    if ((ring >>> 24) < MIN_RING_ALPHA) ring = (ring & 0x00FFFFFF) | (MIN_RING_ALPHA << 24);
                    node.ringColor = ring;
                }
                if (actions.size() >= MAX_FOCUSABLE) throw new JSONException("layout actions");
                actions.add(node);
            }
            Object children = json.opt("children");
            if (children != null && node.container()) {
                if (!(children instanceof JSONArray)) throw new JSONException("children");
                JSONArray array = (JSONArray) children;
                if (type == SCROLL && array.length() != 1) throw new JSONException("scroll child");
                List<Node> list = new ArrayList<>();
                for (int i = 0; i < array.length(); i++) {
                    Object raw = array.get(i);
                    if (!(raw instanceof JSONObject)) throw new JSONException("child");
                    Node child = node((JSONObject) raw, type, depth + 1, inAction || node.focusable(),
                            inScroll || type == SCROLL);
                    if (child != null) list.add(child);
                }
                node.children = Collections.unmodifiableList(list);
            } else if (type == SCROLL) {
                throw new JSONException("scroll child");
            }
            return node;
        }
    }

    private static int type(String name) {
        switch (name) {
            case "box": return BOX;
            case "row": return ROW;
            case "column": return COLUMN;
            case "scroll": return SCROLL;
            case "text": return TEXT;
            case "image": return IMAGE;
            case "progress": return PROGRESS;
            default: return -1;
        }
    }

    private static float number(JSONObject json, String key, float min, float max, float fallback) throws JSONException {
        if (!json.has(key)) return fallback;
        Object raw = json.get(key);
        if (!(raw instanceof Number)) throw new JSONException(key);
        double value = ((Number) raw).doubleValue();
        if (Double.isNaN(value) || Double.isInfinite(value)) throw new JSONException(key);
        return (float) Math.max(min, Math.min(max, value));
    }

    private static boolean flag(JSONObject json, String key, boolean fallback) throws JSONException {
        if (!json.has(key)) return fallback;
        Object raw = json.get(key);
        if (!(raw instanceof Boolean)) throw new JSONException(key);
        return (Boolean) raw;
    }

    private static float size(JSONObject json, String key) throws JSONException {
        if (!json.has(key)) return WRAP;
        Object raw = json.get(key);
        if (raw instanceof String) return "fill".equals(raw) ? FILL : WRAP;
        return number(json, key, 0, 4000, 0);
    }

    private static float[] edges(JSONObject json, String key) throws JSONException {
        float[] edges = new float[4];
        if (!json.has(key)) return edges;
        Object raw = json.get(key);
        if (raw instanceof JSONArray) {
            JSONArray array = (JSONArray) raw;
            if (array.length() != 4) throw new JSONException(key);
            JSONObject holder = new JSONObject();
            for (int i = 0; i < 4; i++) { holder.put("v", array.get(i)); edges[i] = number(holder, "v", 0, 200, 0); }
        } else {
            float all = number(json, key, 0, 200, 0);
            for (int i = 0; i < 4; i++) edges[i] = all;
        }
        return edges;
    }

    private static int choice(JSONObject json, String key, int fallback, String... names) throws JSONException {
        if (!json.has(key)) return fallback;
        Object raw = json.get(key);
        if (!(raw instanceof String)) throw new JSONException(key);
        for (int i = 0; i < names.length; i++) if (names[i].equals(raw)) return i;
        return fallback;
    }

    /** {@code #RRGGBB}, {@code #AARRGGBB} or, where {@code tokens} allows, a host text colour. */
    private static int color(JSONObject json, String key, int fallback, boolean tokens) throws JSONException {
        if (!json.has(key)) return fallback;
        Object raw = json.get(key);
        if (!(raw instanceof String)) throw new JSONException(key);
        return color((String) raw, key, fallback, tokens);
    }

    private static int color(String value, String key, int fallback, boolean tokens) throws JSONException {
        if (value.startsWith("#")) {
            if (value.length() != 7 && value.length() != 9) throw new JSONException(key);
            long parsed = 0;
            for (int i = 1; i < value.length(); i++) {
                int digit = Character.digit(value.charAt(i), 16);
                if (digit < 0) throw new JSONException(key);
                parsed = parsed << 4 | digit;
            }
            return value.length() == 7 ? (int) (0xFF000000L | parsed) : (int) parsed;
        }
        if (tokens) {
            if ("@text".equals(value)) return TEXT_COLOR;
            if ("@textSecondary".equals(value)) return TEXT_SECONDARY;
            if ("@textMuted".equals(value)) return TEXT_MUTED;
        }
        return fallback;
    }

    private static Fill fill(JSONObject json, String key, boolean surfaces) throws JSONException {
        if (!json.has(key)) return null;
        Object raw = json.get(key);
        if (raw instanceof String) {
            String value = (String) raw;
            if (value.startsWith("#")) return new Fill(NO_SURFACE, new int[]{color(value, key, 0, false)}, 270);
            if (surfaces && "@surface".equals(value)) return new Fill(SURFACE, null, 270);
            if (surfaces && "@surfaceMedia".equals(value)) return new Fill(SURFACE_MEDIA, null, 270);
            return null;
        }
        if (!(raw instanceof JSONObject)) throw new JSONException(key);
        JSONObject gradient = (JSONObject) raw;
        Object stops = gradient.opt("colors");
        if (!(stops instanceof JSONArray) || ((JSONArray) stops).length() < 2 || ((JSONArray) stops).length() > 3)
            throw new JSONException(key);
        JSONArray array = (JSONArray) stops;
        int[] colors = new int[array.length()];
        for (int i = 0; i < colors.length; i++) {
            Object stop = array.get(i);
            if (!(stop instanceof String) || !((String) stop).startsWith("#")) throw new JSONException(key);
            colors[i] = color((String) stop, key, 0, false);
        }
        int angle = 270;
        if (gradient.has("angle")) {
            int requested = Math.round(number(gradient, "angle", 0, 315, 270));
            if (requested % 45 == 0) angle = requested;
        }
        return new Fill(NO_SURFACE, colors, angle);
    }

    /** Direction keys, as indices into a {@code {left, top, right, bottom}} rectangle's far edge. */
    static final int GO_LEFT = 0, GO_UP = 1, GO_RIGHT = 2, GO_DOWN = 3;

    /**
     * The index of the rectangle to focus next from {@code from}, or -1 when nothing lies that way. Rectangles
     * are {@code {left, top, right, bottom}}. One that overlaps the source across the direction of travel (a
     * neighbour in the same row or column) always wins over a diagonal one; among those the nearest wins, and of
     * two equally near the one whose middle is closer to the source's. Middles within two pixels count as the same,
     * so the earlier candidate wins a tie whatever the screen's rounding did to two cards of one size.
     */
    static int nextFocus(int[] from, List<int[]> candidates, int direction) {
        boolean horizontal = direction == GO_LEFT || direction == GO_RIGHT;
        boolean forward = direction == GO_RIGHT || direction == GO_DOWN;
        int nearEdge = horizontal ? 0 : 1, farEdge = nearEdge + 2, crossNear = horizontal ? 1 : 0, crossFar = crossNear + 2;
        float fromCenter = (from[nearEdge] + from[farEdge]) / 2f, fromCross = (from[crossNear] + from[crossFar]) / 2f;
        int best = -1;
        boolean bestBeam = false;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            int[] to = candidates.get(i);
            if (to == from) continue;
            float center = (to[nearEdge] + to[farEdge]) / 2f;
            if (forward ? center <= fromCenter : center >= fromCenter) continue;
            int distance = Math.max(0, forward ? to[nearEdge] - from[farEdge] : from[nearEdge] - to[farEdge]);
            boolean beam = to[crossNear] < from[crossFar] && to[crossFar] > from[crossNear];
            // A diagonal target must be wholly past the source, or Up from a row's end would jump sideways.
            if (!beam && (forward ? to[nearEdge] < from[farEdge] : to[farEdge] > from[nearEdge])) continue;
            float offset = Math.abs((to[crossNear] + to[crossFar]) / 2f - fromCross);
            double score = beam ? distance + offset / 1000.0 : Math.sqrt((double) distance * distance + 4.0 * offset * offset);
            double tie = beam ? 0.002 : 0;
            if (beam && !bestBeam || beam == bestBeam && score < bestScore - tie) { best = i; bestBeam = beam; bestScore = score; }
        }
        return best;
    }
}
