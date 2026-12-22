package com.gentv.example;

import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Layout (level 1) pages beyond the two in {@link ContentService}: arrangements the fixed templates cannot draw, values
 * at and past every limit, and snapshots a host has to refuse. Each page is one mode of this sample.
 *
 * A host is expected to draw every mode except the ones {@link #refused} names, which it must reject whole.
 */
final class LayoutGallery {
    static final String[] MODES = {
            "layout_dashboard", "layout_mosaic", "layout_poster", "layout_shelves", "layout_images", "layout_live",
            "layout_max", "layout_extreme", "layout_unknown", "layout_bytes",
            "layout_over_nodes", "layout_over_depth", "layout_over_focus", "layout_over_images", "layout_over_scroll",
            "layout_over_bytes", "layout_bad_type", "layout_bad_color", "layout_bad_nested", "layout_bad_image",
            "layout_bad_id", "layout_bad_level"};
    static final String[] NAMES = {
            "布局：仪表盘（渐变、描边、着色图标、多行文字）", "布局：拼贴（大小不一的卡片）", "布局：整幅海报加叠层",
            "布局：两排各自滚动", "布局：图片压力（超大、极长、透明、失效）", "布局：每 3 秒刷新一次",
            "压力：正好到上限（96 节点 / 24 焦点 / 16 图 / 2 滚动 / 8 层）", "压力：越界数值（全部钳制）",
            "压力：未知类型与属性（向前兼容）", "压力：接近 64 KB",
            "应被拒绝：97 个节点", "应被拒绝：9 层", "应被拒绝：25 个焦点", "应被拒绝：17 张图", "应被拒绝：3 个滚动",
            "应被拒绝：超过 64 KB", "应被拒绝：属性类型不对", "应被拒绝：颜色格式不对", "应被拒绝：操作嵌套操作",
            "应被拒绝：图片没有尺寸", "应被拒绝：重复的 id", "应被拒绝：级别高于宿主"};

    static boolean has(String mode) { return java.util.Arrays.asList(MODES).contains(mode); }

    /** True for a page the host must reject: it then shows no content for this app. */
    static boolean refused(String mode) { return mode.startsWith("layout_over_") || mode.startsWith("layout_bad_"); }

    private final String pkg, target;
    private final int width, height, tick;

    private LayoutGallery(String pkg, int width, int height, int tick) {
        this.pkg = pkg; this.target = pkg + "/com.gentv.example.ExampleActivity";
        this.width = width; this.height = height; this.tick = tick;
    }

    /** The {@code layout} object for {@code mode}; {@code tick} counts the requests answered so far. */
    static JSONObject build(String mode, String pkg, int widthDp, int heightDp, int tick) throws JSONException {
        LayoutGallery g = new LayoutGallery(pkg, widthDp, heightDp, tick);
        switch (mode) {
            case "layout_dashboard": return g.dashboard();
            case "layout_mosaic": return g.mosaic();
            case "layout_poster": return g.poster();
            case "layout_shelves": return g.shelves();
            case "layout_images": return g.images();
            case "layout_live": return g.live();
            case "layout_max": return g.max("");
            case "layout_extreme": return g.extreme();
            case "layout_unknown": return g.unknown();
            case "layout_bytes": return g.bytes(false);
            case "layout_over_bytes": return g.bytes(true);
            default:
                if (mode.startsWith("layout_over_")) return g.max(mode.substring("layout_over_".length()));
                return g.bad(mode.substring("layout_bad_".length()));
        }
    }

    private static JSONObject node(String type) throws JSONException { return new JSONObject().put("type", type); }
    private static JSONObject text(String value, double size) throws JSONException { return node("text").put("text", value).put("size", size); }
    private static JSONArray edges(int start, int top, int end, int bottom) { return new JSONArray().put(start).put(top).put(end).put(bottom); }
    private static JSONArray list(JSONObject... nodes) { JSONArray array = new JSONArray(); for (JSONObject n : nodes) array.put(n); return array; }
    private static JSONObject border(double width, String color) throws JSONException { return new JSONObject().put("width", width).put("color", color); }

    private static JSONObject gradient(int angle, String... colors) throws JSONException {
        JSONArray stops = new JSONArray();
        for (String color : colors) stops.put(color);
        return new JSONObject().put("colors", stops).put("angle", angle);
    }

    private static String repeat(String part, int times) {
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < times; i++) all.append(part);
        return all.toString();
    }

    /** Makes {@code node} an action that opens this sample's page with {@code id} as its action id. */
    private JSONObject act(JSONObject node, String id, String label) throws JSONException {
        return node.put("id", id).put("label", label).put("action", new JSONObject().put("activity", target).put("actionId", id));
    }

    private String raw(int id) { return "android.resource://" + pkg + "/" + id; }
    private String landscape() { return raw(R.raw.landscape); }

    /** The root always fills the canvas, so each page puts one band of its own height inside it. */
    private int band(int most) { return Math.min(most, Math.max(120, height)); }

    private static JSONObject page(JSONObject content, String initialFocus) throws JSONException {
        JSONObject layout = new JSONObject().put("level", 1).put("root", node("box").put("children", list(content)));
        return initialFocus == null ? layout : layout.put("initialFocus", initialFocus);
    }

    private static JSONObject chip(String label) throws JSONException {
        return node("box").put("radius", 64).put("padding", edges(10, 3, 10, 3)).put("border", border(1, "#80FFFFFF"))
                .put("children", list(text(label, 11)));
    }

    /** Uneven columns: a three-stop gradient with a border, tinted icons, end-aligned text and bars of falling opacity. */
    private JSONObject dashboard() throws JSONException {
        JSONObject hero = node("column").put("weight", 3).put("height", "fill").put("padding", edges(22, 16, 22, 16))
                .put("radius", 28).put("background", gradient(45, "#CC1B2A6B", "#CC6A2C91", "#CCE0527A"))
                .put("border", border(1, "#40FFFFFF")).put("children", list(
                        text("NOW PLAYING", 11).put("letterSpacing", 0.3).put("color", "@textMuted").put("fontWeight", "bold"),
                        text("72%", 60).put("fontWeight", "light").put("shadow", false),
                        node("progress").put("value", 0.72).put("height", 6).put("color", "#FFD166")
                                .put("trackColor", "#33FFFFFF").put("margin", edges(0, 2, 0, 10)),
                        node("row").put("gap", 8).put("children", list(chip("4K"), chip("杜比"), chip("中文字幕"))),
                        node("box").put("weight", 1),
                        text("一段较长的说明文字，用来检查多行、行距和省略号：超过三行的部分应当被截断并以省略号结尾，"
                                + "而不是撑高卡片或者溢出到卡片之外。这里继续写一些字，保证它在任何宽度下都确实超过三行。", 12)
                                .put("maxLines", 3).put("lineSpacing", 1.4).put("color", "@textSecondary")));
        JSONArray rows = new JSONArray();
        String[][] items = {{"resume", "继续播放", "第 3 集 · 12:40", "#FFD166"}, {"queue", "加入片单", "已收藏 18 部", "#7AE582"}};
        for (String[] item : items) {
            rows.put(act(node("row").put("weight", 1).put("width", "fill").put("padding", edges(16, 0, 16, 0)).put("gap", 12)
                    .put("radius", 20).put("background", "@surface")
                    .put("focus", new JSONObject().put("scale", 1.06).put("ring", item[3])
                            .put("background", gradient(0, "#FF2B5876", "#FF4E4376")))
                    .put("children", list(
                            node("image").put("src", raw(R.raw.stress_alpha)).put("width", 34).put("height", 34)
                                    .put("tint", item[3]).put("alpha", true).put("alignY", "center"),
                            node("column").put("weight", 1).put("alignY", "center").put("children", list(
                                    text(item[1], 16).put("fontWeight", "medium").put("textAlign", "end").put("width", "fill"),
                                    text(item[2], 11).put("color", "@textSecondary").put("textAlign", "end").put("width", "fill"))))),
                    "dash-" + item[0], item[1]));
        }
        JSONArray bars = new JSONArray().put(node("box").put("weight", 1));
        for (int i = 0; i < 6; i++) {
            bars.put(node("box").put("width", 20 + i * 12).put("height", 9).put("radius", 3).put("alignX", "center")
                    .put("background", "#FF7AE582").put("opacity", 0.25 + i * 0.15));
        }
        bars.put(text("响度", 11).put("color", "@textMuted").put("alignX", "center").put("margin", edges(0, 6, 0, 0)));
        return page(node("row").put("width", "fill").put("height", band(250)).put("alignY", "center").put("gap", 12).put("children", list(
                hero,
                node("column").put("weight", 2).put("height", "fill").put("gap", 12).put("children", rows),
                node("column").put("width", 110).put("height", "fill").put("gap", 4).put("padding", edges(0, 10, 0, 10))
                        .put("radius", 20).put("background", "#40000000").put("children", bars))), "dash-resume");
    }

    private JSONObject tile(String id, String title, double scale, String ring) throws JSONException {
        return act(node("box").put("radius", 14).put("background", gradient(315, "#FF24506B", "#FF0B1F2A"))
                .put("focus", new JSONObject().put("scale", scale).put("ring", ring))
                .put("children", list(text(title, 13).put("fontWeight", "medium").put("alignX", "center").put("alignY", "center"))), id, title);
    }

    /** Cards of very different sizes, so focus has to travel by position and not along one row. */
    private JSONObject mosaic() throws JSONException {
        JSONObject caption = node("column").put("width", "fill").put("alignY", "bottom").put("padding", edges(16, 28, 16, 14))
                .put("background", gradient(270, "#00060910", "#E6060910")).put("children", list(
                        text("山与海", 24).put("fontWeight", "bold"),
                        text("大卡片 · 占两份宽度", 12).put("color", "@textSecondary")));
        JSONObject big = act(node("box").put("weight", 2).put("height", "fill").put("radius", 24).put("background", "@surfaceMedia")
                .put("children", list(node("image").put("src", landscape()).put("width", "fill").put("height", "fill"), caption)),
                "mo-big", "山与海");
        JSONObject middle = node("column").put("weight", 1).put("height", "fill").put("gap", 10).put("children", list(
                tile("mo-top", "宽卡片", 1.04, "#FFFFFFFF").put("weight", 1).put("width", "fill"),
                node("row").put("weight", 1).put("width", "fill").put("gap", 10).put("children", list(
                        tile("mo-a", "小 A", 1.08, "#FFFFD166").put("weight", 1).put("height", "fill"),
                        tile("mo-b", "小 B", 1.08, "#FF7AE582").put("weight", 1).put("height", "fill")))));
        JSONArray pills = new JSONArray();
        String[] names = {"全部", "电影", "纪录片"};
        for (int i = 0; i < names.length; i++) {
            // The action sits on a text node itself: its own background, radius and padding make the pill.
            pills.put(act(text(names[i], 14).put("width", "fill").put("textAlign", "center").put("padding", edges(0, 8, 0, 8))
                    .put("radius", 64).put("background", "@surface").put("focus", new JSONObject().put("scale", 1.0)), "mo-pill-" + i, names[i]));
        }
        return page(node("row").put("width", "fill").put("height", band(250)).put("alignY", "center").put("gap", 10).put("children", list(
                big, middle,
                node("column").put("width", 140).put("height", "fill").put("gap", 8).put("justify", "center").put("children", pills))),
                "mo-big");
    }

    /** One picture over the whole canvas with a side-to-side scrim, and content anchored to the bottom end corner. */
    private JSONObject poster() throws JSONException {
        JSONArray buttons = new JSONArray();
        String[] names = {"播放", "预告片", "稍后看"};
        for (int i = 0; i < names.length; i++) {
            buttons.put(act(node("box").put("radius", 64).put("padding", edges(18, 7, 18, 7)).put("background", "#33FFFFFF")
                    .put("border", border(1, "#66FFFFFF")).put("focus", new JSONObject().put("background", "#FF3A7BD5"))
                    .put("children", list(text(names[i], 14).put("fontWeight", "medium"))), "po-" + i, names[i]));
        }
        JSONObject words = node("column").put("alignX", "end").put("alignY", "bottom").put("padding", 22).put("children", list(
                text("山与海", 40).put("fontWeight", "bold").put("alignX", "end"),
                text("纪录片 · 2026 · 6 集", 13).put("color", "@textSecondary").put("alignX", "end").put("letterSpacing", 0.08),
                node("row").put("gap", 10).put("alignX", "end").put("margin", edges(0, 12, 0, 0)).put("children", buttons)));
        JSONObject root = node("box").put("children", list(
                node("box").put("width", "fill").put("height", "fill").put("radius", 24).put("children", list(
                        node("image").put("src", landscape()).put("width", "fill").put("height", "fill"),
                        node("box").put("width", "fill").put("height", "fill").put("background", gradient(0, "#00050814", "#F2050814")),
                        words))));
        return new JSONObject().put("level", 1).put("initialFocus", "po-0").put("root", root);
    }

    /** Two shelves that scroll on their own: a row of chips above a row of posters. */
    private JSONObject shelves() throws JSONException {
        JSONArray chips = new JSONArray(), posters = new JSONArray();
        String[] names = {"推荐", "电影", "剧集", "纪录片", "动画", "综艺", "音乐", "体育", "少儿", "更多分类"};
        for (int i = 0; i < names.length; i++) {
            chips.put(act(text(names[i], 13).put("padding", edges(16, 6, 16, 6)).put("radius", 64).put("background", "@surface"),
                    "sh-chip-" + i, names[i]));
        }
        for (int i = 0; i < 12; i++) {
            posters.put(act(node("box").put("width", 150).put("height", "fill").put("radius", 14).put("background", "@surfaceMedia")
                    .put("children", list(
                            node("image").put("src", landscape()).put("width", "fill").put("height", "fill"),
                            text("第 " + (i + 1) + " 部", 13).put("fontWeight", "medium").put("alignY", "bottom").put("margin", edges(10, 0, 10, 8)))),
                    "sh-film-" + i, "第 " + (i + 1) + " 部"));
        }
        return page(node("column").put("width", "fill").put("height", band(250)).put("alignY", "center").put("gap", 4).put("children", list(
                node("scroll").put("width", "fill").put("padding", edges(10, 6, 10, 6))
                        .put("children", list(node("row").put("gap", 8).put("children", chips))),
                node("scroll").put("width", "fill").put("weight", 1).put("padding", edges(10, 8, 10, 8))
                        .put("children", list(node("row").put("gap", 12).put("height", "fill").put("children", posters))))),
                "sh-film-0");
    }

    private JSONObject cell(String label, JSONObject image) throws JSONException {
        return node("box").put("weight", 1).put("height", "fill").put("radius", 10).put("background", gradient(315, "#FF6A2C91", "#FF1B2A6B"))
                .put("children", list(image.put("width", "fill").put("height", "fill"),
                        text(label, 10).put("alignY", "bottom").put("margin", edges(6, 0, 6, 4))));
    }

    /** Sixteen pictures: far larger than the node, extreme ratios, clear pixels, tinting, and two that cannot load. */
    private JSONObject images() throws JSONException {
        JSONObject first = node("row").put("weight", 1).put("width", "fill").put("gap", 8).put("children", list(
                cell("4000×3000 裁切", node("image").put("src", raw(R.raw.stress_huge))),
                cell("4000×3000 完整", node("image").put("src", raw(R.raw.stress_huge)).put("fit", "contain")),
                cell("240×6000 裁切", node("image").put("src", raw(R.raw.stress_tall))),
                cell("240×6000 完整", node("image").put("src", raw(R.raw.stress_tall)).put("fit", "contain")),
                cell("6000×240 裁切", node("image").put("src", raw(R.raw.stress_wide))),
                cell("6000×240 完整", node("image").put("src", raw(R.raw.stress_wide)).put("fit", "contain")),
                cell("透明 alpha", node("image").put("src", raw(R.raw.stress_alpha)).put("fit", "contain").put("alpha", true)),
                cell("透明未声明", node("image").put("src", raw(R.raw.stress_alpha)).put("fit", "contain"))));
        JSONObject second = node("row").put("weight", 1).put("width", "fill").put("gap", 8).put("children", list(
                cell("着色", node("image").put("src", raw(R.raw.stress_alpha)).put("fit", "contain").put("alpha", true).put("tint", "#FFD166")),
                cell("资源不存在", node("image").put("src", "android.resource://" + pkg + "/0")),
                cell("9000 像素宽", node("image").put("src", raw(R.raw.stress_over))),
                cell("圆角 64", node("image").put("src", landscape()).put("radius", 64)),
                cell("不透明度 0.35", node("image").put("src", landscape()).put("opacity", 0.35)),
                cell("描边 4", node("image").put("src", landscape()).put("border", border(4, "#FFFFD166"))),
                cell("完整显示", node("image").put("src", landscape()).put("fit", "contain")),
                act(cell("可点击", node("image").put("src", landscape())), "img-open", "可点击的图片")));
        return page(node("column").put("width", "fill").put("height", band(250)).put("alignY", "center").put("gap", 8)
                .put("children", list(first, second)), "img-open");
    }

    /** Different on every request: sizes, values and one card that comes and goes, with the same ids throughout. */
    private JSONObject live() throws JSONException {
        JSONArray cards = new JSONArray();
        for (int i = 0; i < 6; i++) {
            if (i == 5 && tick % 2 == 1) continue;
            cards.put(act(node("column").put("width", 96 + (i + tick) % 3 * 24).put("height", "fill").put("padding", 12)
                    .put("radius", 16).put("background", "@surface").put("children", list(
                            text("卡片 " + (i + 1), 14).put("fontWeight", "medium"),
                            text("第 " + tick + " 次", 11).put("color", "@textSecondary"),
                            node("box").put("weight", 1),
                            node("progress").put("value", (tick * 7 + i * 13) % 100 / 100.0))),
                    "live-" + i, "卡片 " + (i + 1)));
        }
        return page(node("column").put("width", "fill").put("height", band(220)).put("alignY", "center").put("gap", 8).put("children", list(
                text("已刷新 " + tick + " 次 · 焦点应留在同一张卡片上", 13).put("color", "@textSecondary"),
                node("row").put("weight", 1).put("width", "fill").put("gap", 10).put("children", cards))), "live-0");
    }

    /**
     * Exactly at every level 1 limit: 96 nodes, 24 actions, 16 pictures, 2 shelves and a chain 8 deep.
     * {@code over} pushes one of them a single step past it.
     */
    private JSONObject max(String over) throws JSONException {
        int captions = over.equals("nodes") ? 21 : over.equals("depth") || over.equals("images") ? 19 : 20;
        JSONArray column = new JSONArray();
        for (int shelf = 0; shelf < 2; shelf++) {
            JSONArray cards = new JSONArray();
            for (int i = 0; i < 12; i++) {
                int n = shelf * 12 + i;
                JSONArray inside = new JSONArray();
                if (i < (over.equals("images") && shelf == 1 ? 9 : 8)) {
                    inside.put(node("image").put("src", landscape()).put("width", "fill").put("height", "fill"));
                }
                inside.put(text("#" + (n + 1), 13).put("fontWeight", "bold").put("margin", edges(8, 6, 8, 0)));
                if (n < captions) inside.put(text("节点", 10).put("color", "@textSecondary").put("alignY", "bottom").put("margin", edges(8, 0, 8, 6)));
                cards.put(act(node("box").put("width", 92).put("height", "fill").put("radius", 12).put("background", "@surfaceMedia")
                        .put("children", inside), "max-" + n, "卡片 " + (n + 1)));
            }
            column.put(node("scroll").put("weight", 1).put("width", "fill").put("padding", edges(8, 6, 8, 6))
                    .put("children", list(node("row").put("gap", 8).put("height", "fill").put("children", cards))));
        }
        if (over.equals("scroll")) {
            column.put(node("scroll").put("width", "fill").put("children", list(text("第三个滚动容器", 11))));
        } else {
            // Root is level 1 and the column level 2, so boxes at 3 to 7 put this text at level 8.
            JSONObject deep = text("这行文字在第 8 层", 11).put("color", "@textMuted");
            if (over.equals("depth")) deep = node("box").put("children", list(deep));
            for (int level = 7; level >= 3; level--) deep = node("box").put("padding", edges(2, 0, 0, 0)).put("children", list(deep));
            if (over.equals("focus")) act(deep, "max-extra", "第 25 个操作");
            column.put(deep);
        }
        return page(node("column").put("width", "fill").put("height", band(280)).put("alignY", "center").put("gap", 2)
                .put("children", column), "max-0");
    }

    /** Every number far outside its range. A host clamps each one and still draws the page. */
    private JSONObject extreme() throws JSONException {
        JSONObject veil = node("box").put("width", 99999).put("height", 99999).put("opacity", 5).put("radius", 999)
                .put("background", "#22FF00FF").put("border", border(99, "#80FFFFFF"));
        JSONObject sizes = node("column").put("width", 120).put("height", "fill").put("children", list(
                text("巨", 500).put("fontWeight", "bold"),
                text("字号 1 的小字", 1).put("margin", -50)));
        JSONObject words = node("column").put("weight", 1000).put("height", "fill").put("gap", 6).put("children", list(
                text(repeat("没有空格的超长文字", 22), 12).put("maxLines", 99).put("lineSpacing", 0).put("width", "fill"),
                text("English 中文 العربية עברית ไทย 😀👨‍👩‍👧‍👦 混排", 14).put("letterSpacing", 9).put("maxLines", 2).put("width", "fill"),
                node("box").put("padding", edges(9999, 0, 0, 0)).put("background", "#40FFFFFF").put("radius", 6)
                        .put("children", list(text("内边距被钳制到 200", 11))),
                node("row").put("gap", 8).put("children", list(
                        // Ratios past both ends: 100 becomes 5 and 0.01 becomes 0.2.
                        node("image").put("src", landscape()).put("width", 60).put("aspect", 100),
                        node("image").put("src", landscape()).put("height", 40).put("aspect", 0.01),
                        act(node("box").put("padding", edges(14, 6, 14, 6)).put("radius", 64).put("background", "@surface")
                                .put("children", list(text("正常按钮", 13))), "ex-ok", "正常按钮"),
                        act(node("box").put("padding", edges(14, 6, 14, 6)).put("radius", 64).put("background", "@surface")
                                .put("focus", new JSONObject().put("scale", 3).put("ring", "#00FF0000"))
                                .put("children", list(text("放大 3 倍 · 透明焦点环", 13))), "ex-scale", "放大 3 倍"),
                        // No room at all: this one must never take focus.
                        act(node("box").put("width", 0).put("height", 0), "ex-zero", "零尺寸"))),
                // A spacer as wide as the screen pushes the last action off the canvas; it must not take focus either.
                node("row").put("children", list(node("box").put("width", 4000).put("height", 4),
                        act(node("box").put("width", 80).put("height", 20).put("background", "#FFFF0000"), "ex-off", "画布之外")))));
        JSONObject sliver = node("box").put("weight", 1).put("height", "fill").put("background", "#FFFFD166");
        return page(node("box").put("width", "fill").put("height", band(250)).put("alignY", "center").put("children", list(
                veil,
                node("row").put("width", "fill").put("height", "fill").put("gap", 10).put("padding", 14)
                        .put("children", list(sizes, words, sliver)))), "ex-ok");
    }

    /** What a newer app might send: types, properties, names and colours this level does not define. */
    private JSONObject unknown() throws JSONException {
        return page(node("column").put("width", "fill").put("height", band(220)).put("alignY", "center").put("gap", 8)
                .put("padding", 18).put("radius", 20).put("background", "@surface").put("blur", 24).put("elevation", "high")
                .put("children", list(
                        node("hologram").put("depth", 3).put("fallback", text("未知类型 hologram：这里显示它的 fallback", 14)),
                        node("particles").put("count", 500),
                        node("carousel").put("fallback", node("sparkline").put("fallback", text("两层未知类型：显示最里面的 fallback", 14))),
                        text("未知属性、未知枚举和未知宿主色都按默认值处理", 14).put("rotate", 45).put("fontWeight", "black")
                                .put("textAlign", "justify").put("color", "@accent"),
                        // "gap" does not apply to a box, so even a wrong type for it is ignored.
                        node("box").put("gap", "wide").put("alignX", "stretch").put("background", "@glass").put("children", list(
                                text("box 上的 gap 不适用，被忽略", 12).put("color", "@textSecondary"))),
                        node("box").put("weight", 1),
                        act(node("box").put("padding", edges(16, 7, 16, 7)).put("radius", 64).put("background", "#33FFFFFF")
                                .put("focus", new JSONObject().put("scale", 1.05).put("glow", true))
                                .put("children", list(text("仍然可以点击", 13))), "un-ok", "仍然可以点击"))), "un-ok");
    }

    /** As much text as fits. {@code over} adds enough ignored data to pass the snapshot's 65,536-byte limit. */
    private JSONObject bytes(boolean over) throws JSONException {
        String block = repeat("桌面内容压力测试", 25);
        JSONArray rows = new JSONArray();
        for (int row = 0; row < 5; row++) {
            JSONArray cells = new JSONArray();
            for (int i = 0; i < 17; i++) {
                JSONObject cell = text(block, 10).put("weight", 1).put("maxLines", 3).put("color", "@textSecondary");
                // An unknown property is ignored but still counts towards the size.
                if (over) cell.put("note", block);
                cells.put(cell);
            }
            rows.put(node("row").put("weight", 1).put("width", "fill").put("gap", 6).put("children", cells));
        }
        JSONObject column = node("column").put("width", "fill").put("height", band(250)).put("alignY", "center").put("gap", 4)
                .put("children", rows);
        if (!over) {
            // Fill up to just under the limit, leaving room for the snapshot's other fields.
            int room = 65000 - page(column, null).toString().getBytes(StandardCharsets.UTF_8).length;
            if (room > 0) column.put("note", repeat("x", room));
        }
        return page(column, null);
    }

    /** One small page, broken in a single way. */
    private JSONObject bad(String how) throws JSONException {
        JSONObject title = text("这一页不应该显示出来", 18);
        JSONObject button = act(node("box").put("padding", 12).put("radius", 12).put("background", "@surface")
                .put("children", list(text("按钮", 14))), "bad-ok", "按钮");
        JSONObject picture = node("image").put("src", landscape()).put("width", 80).put("height", 45);
        if (how.equals("type")) title.put("size", "big");
        if (how.equals("color")) title.put("color", "#12345");
        if (how.equals("nested")) button.put("children", list(act(text("里面还有一个操作", 14), "bad-inner", "内层操作")));
        if (how.equals("image")) { picture.remove("width"); picture.remove("height"); }
        if (how.equals("id")) title.put("id", "bad-ok");
        JSONObject layout = page(node("row").put("gap", 12).put("alignY", "center").put("children", list(title, button, picture)), "bad-ok");
        return how.equals("level") ? layout.put("level", 2) : layout;
    }
}
