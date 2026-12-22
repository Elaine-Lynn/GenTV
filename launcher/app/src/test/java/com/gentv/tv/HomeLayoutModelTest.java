package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class HomeLayoutModelTest {
    private static JSONObject node(String type) throws Exception { return new JSONObject().put("type", type); }
    private static JSONObject text(String value) throws Exception { return node("text").put("text", value); }
    private static JSONObject image() throws Exception {
        return node("image").put("src", "content://com.example.images/cover/v1").put("width", 40).put("height", 40);
    }
    private static JSONObject action(String id) throws Exception {
        return node("box").put("id", id).put("label", "Open " + id).put("width", 100).put("height", 60)
                .put("action", new JSONObject().put("activity", "example/.Main").put("actionId", id));
    }
    private static JSONObject with(JSONObject parent, JSONObject... children) throws Exception {
        JSONArray array = new JSONArray();
        for (JSONObject child : children) array.put(child);
        return parent.put("children", array);
    }
    private static JSONObject snapshot(JSONObject root) throws Exception {
        return new JSONObject().put("protocolMajor", 1).put("snapshotId", "one").put("template", "layout")
                .put("title", "Forecast").put("privacy", "public").put("ttlSeconds", 30).put("items", new JSONArray())
                .put("layout", new JSONObject().put("level", 1).put("root", root));
    }
    private static HomeLayoutModel parse(JSONObject root) throws Exception {
        return HomeContentModel.parse(snapshot(root).toString()).layout;
    }
    private static void rejects(JSONObject snapshot) throws Exception {
        try { HomeContentModel.parse(snapshot.toString()); fail("accepted a malformed layout"); } catch (JSONException expected) { }
    }
    private static void rejectsRoot(JSONObject root) throws Exception { rejects(snapshot(root)); }

    @Test public void acceptsADisplayOnlyLayoutWithoutItems() throws Exception {
        HomeContentModel model = HomeContentModel.parse(snapshot(with(node("row").put("gap", 18),
                with(node("column").put("width", 260).put("height", "fill").put("background", "@surface").put("radius", 20)
                        .put("padding", new JSONArray(Arrays.asList(24, 20, 24, 20))),
                        text("18°").put("size", 64).put("fontWeight", "light"),
                        text("多云").put("color", "@textSecondary")))).toString());
        assertTrue(model.items.isEmpty());
        assertFalse(model.empty());
        HomeLayoutModel.Node column = model.layout.root.children.get(0);
        assertEquals(HomeLayoutModel.COLUMN, column.type);
        assertEquals(HomeLayoutModel.FILL, column.height, 0);
        assertEquals(HomeLayoutModel.SURFACE, column.background.surface);
        assertEquals(20, column.padding[1], 0);
        assertEquals(HomeLayoutModel.LIGHT, column.children.get(0).fontWeight);
        assertEquals(HomeLayoutModel.TEXT_SECONDARY, column.children.get(1).color);
        assertTrue(model.layout.actions.isEmpty());
    }

    @Test public void layoutSnapshotsCarryNoItems() throws Exception {
        rejects(snapshot(text("a")).put("items", new JSONArray().put(new JSONObject().put("id", "x").put("title", "X"))));
    }

    @Test public void layoutObjectAndLevelAreRequired() throws Exception {
        JSONObject missing = snapshot(text("a"));
        missing.remove("layout");
        rejects(missing);
        JSONObject noLevel = snapshot(text("a"));
        noLevel.getJSONObject("layout").remove("level");
        rejects(noLevel);
        JSONObject noRoot = snapshot(text("a"));
        noRoot.getJSONObject("layout").remove("root");
        rejects(noRoot);
    }

    @Test public void aLevelThisHostDoesNotDrawIsRejected() throws Exception {
        JSONObject future = snapshot(text("a"));
        future.getJSONObject("layout").put("level", HomeLayoutModel.LEVEL + 1);
        rejects(future);
    }

    @Test public void otherTemplatesIgnoreALayoutObject() throws Exception {
        JSONObject summary = snapshot(text("a")).put("template", "summary")
                .put("items", new JSONArray().put(new JSONObject().put("id", "x").put("title", "X")));
        assertNull(HomeContentModel.parse(summary.toString()).layout);
    }

    @Test public void unknownPropertiesAndEnumValuesFallBackButWrongTypesFail() throws Exception {
        HomeLayoutModel.Node node = parse(text("a").put("future", true).put("textAlign", "justify").put("alignX", "middle")).root;
        assertEquals(HomeLayoutModel.START, node.textAlign);
        assertEquals(HomeLayoutModel.START, node.alignX);
        rejectsRoot(text("a").put("size", "large"));
        rejectsRoot(text("a").put("shadow", "yes"));
        rejectsRoot(text("a").put("textAlign", 1));
        rejectsRoot(node("text").put("text", 5));
        rejectsRoot(node("row").put("children", "none"));
        rejectsRoot(node("box").put("padding", new JSONArray(Arrays.asList(1, 2, 3))));
        rejectsRoot(node("box").put("border", "thin"));
        rejectsRoot(new JSONObject().put("text", "untyped"));
    }

    @Test public void outOfRangeNumbersAreClamped() throws Exception {
        HomeLayoutModel.Node node = parse(text("a").put("size", 400).put("maxLines", 0).put("opacity", 3).put("radius", -5)
                .put("margin", 999).put("width", 99999).put("aspect", 50)).root;
        assertEquals(96, node.size, 0);
        assertEquals(1, node.maxLines);
        assertEquals(1, node.opacity, 0);
        assertEquals(0, node.radius, 0);
        assertEquals(200, node.margin[3], 0);
        assertEquals(4000, node.width, 0);
        assertEquals(5, node.aspect, 0);
    }

    @Test public void aTextNodeHasBothAFlexWeightAndAFontWeight() throws Exception {
        HomeLayoutModel.Node node = parse(with(node("row"), text("a").put("weight", 2).put("fontWeight", "bold"))).root.children.get(0);
        assertEquals(2, node.weight, 0);
        assertEquals(HomeLayoutModel.BOLD, node.fontWeight);
    }

    @Test public void unknownNodeTypesAreSkippedOrReplacedByTheirFallback() throws Exception {
        HomeLayoutModel layout = parse(with(node("column"), node("chart").put("series", new JSONArray()),
                node("chart").put("fallback", text("42%")), text("kept")));
        assertEquals(2, layout.root.children.size());
        assertEquals("42%", layout.root.children.get(0).text);
        assertTrue(HomeContentModel.parse(snapshot(node("hologram")).toString()).empty());
        rejectsRoot(node("chart").put("fallback", "none"));
    }

    @Test public void aLayoutThatDrawsNothingIsEmpty() throws Exception {
        assertTrue(HomeContentModel.parse(snapshot(node("row")).toString()).empty());
        assertTrue(HomeContentModel.parse(snapshot(with(node("row"), node("box"), node("column"))).toString()).empty());
        assertFalse(HomeContentModel.parse(snapshot(node("box").put("background", "#33000000")).toString()).empty());
    }

    @Test public void nodeCountIsBounded() throws Exception {
        JSONObject row = node("row");
        JSONArray children = new JSONArray();
        for (int i = 0; i < HomeLayoutModel.MAX_NODES - 1; i++) children.put(text("n" + i));
        assertEquals(HomeLayoutModel.MAX_NODES - 1, parse(row.put("children", children)).root.children.size());
        children.put(text("one too many"));
        rejectsRoot(row);
    }

    @Test public void treeDepthIsBoundedAndTheDeepestTreeFitsTheJsonNestingLimit() throws Exception {
        JSONObject deepest = text("leaf").put("background", new JSONObject().put("colors", new JSONArray(Arrays.asList("#000000", "#FFFFFF"))));
        for (int depth = 1; depth < HomeLayoutModel.MAX_DEPTH; depth++) deepest = with(node("box"), deepest);
        assertNotNull(parse(deepest));
        rejectsRoot(with(node("box"), deepest));
    }

    @Test public void jsonNestingBeyondTheLimitIsRejectedBeforeParsing() throws Exception {
        String nested = "0";
        for (int i = 0; i < HomeContentModel.MAX_NESTING; i++) nested = "[" + nested + "]";
        HomeContentModel.checkStructure(nested);
        try { HomeContentModel.checkStructure("[" + nested + "]"); fail("accepted deep JSON"); } catch (JSONException expected) { }
    }

    @Test public void actionsNeedAnIdAndALabelAndCannotNest() throws Exception {
        HomeLayoutModel layout = parse(with(node("row"), action("one"), action("two")));
        assertEquals(2, layout.actions.size());
        assertEquals("two", layout.action("two").actionId);
        assertEquals("one", layout.action("example/.Main", "one").id);
        assertNull(layout.action("missing"));
        JSONObject unnamed = action("one");
        unnamed.remove("id");
        rejectsRoot(unnamed);
        JSONObject unlabelled = action("one");
        unlabelled.remove("label");
        rejectsRoot(unlabelled);
        rejectsRoot(with(action("outer"), action("inner")));
        rejectsRoot(action("one").put("action", new JSONObject().put("actionId", "no-activity")));
        rejectsRoot(node("progress").put("value", 0.5).put("id", "p").put("label", "P")
                .put("action", new JSONObject().put("activity", "example/.Main")));
        rejectsRoot(with(node("row"), action("same"), text("a").put("id", "same")));
    }

    @Test public void focusableNodesAreBounded() throws Exception {
        JSONObject row = node("row");
        JSONArray children = new JSONArray();
        for (int i = 0; i < HomeLayoutModel.MAX_FOCUSABLE; i++) children.put(action("a" + i));
        assertEquals(HomeLayoutModel.MAX_FOCUSABLE, parse(row.put("children", children)).actions.size());
        children.put(action("extra"));
        rejectsRoot(row);
    }

    @Test public void theFocusRingCanBeRecolouredButNeverHidden() throws Exception {
        HomeLayoutModel.Node node = parse(action("one").put("focus", new JSONObject().put("scale", 2).put("ring", "#00FF8800")
                .put("background", "#FF102030"))).root;
        assertEquals(1.08f, node.focusScale, 0.0001f);
        assertEquals(HomeLayoutModel.MIN_RING_ALPHA, node.ringColor >>> 24);
        assertEquals(0xFF8800, node.ringColor & 0xFFFFFF);
        assertEquals(0xFF102030, node.focusBackground.colors[0]);
        assertEquals(HomeLayoutModel.RING_COLOR, parse(action("two")).root.ringColor);
    }

    @Test public void imagesUseTheProtocolUriRulesAndNeedAKnownSize() throws Exception {
        assertEquals(1, parse(with(node("row"), image())).root.children.size());
        rejectsRoot(image().put("src", "https://example.com/a.png"));
        rejectsRoot(node("image").put("width", 40).put("height", 40));
        JSONObject unsized = image();
        unsized.remove("height");
        rejectsRoot(with(node("row"), unsized));
        assertNotNull(parse(with(node("row"), new JSONObject(unsized.toString()).put("aspect", 1.6))));
        JSONObject weighted = image().put("weight", 1);
        weighted.remove("width");
        assertNotNull(parse(with(node("row"), weighted)));
        rejectsRoot(with(node("column"), new JSONObject(weighted.toString())));
    }

    @Test public void imageAndScrollCountsAreBounded() throws Exception {
        JSONArray images = new JSONArray();
        for (int i = 0; i <= HomeLayoutModel.MAX_IMAGES; i++) images.put(image());
        rejectsRoot(node("row").put("children", images));
        JSONArray scrolls = new JSONArray();
        for (int i = 0; i <= HomeLayoutModel.MAX_SCROLLS; i++) scrolls.put(with(node("scroll"), node("row")));
        rejectsRoot(node("column").put("children", scrolls));
        rejectsRoot(with(node("scroll"), with(node("row"), with(node("scroll"), node("row")))));
        rejectsRoot(node("scroll"));
        rejectsRoot(with(node("scroll"), text("a"), text("b")));
    }

    @Test public void coloursAreHexOrHostNames() throws Exception {
        assertEquals(0xFF102030, parse(text("a").put("color", "#102030")).root.color);
        assertEquals(0x80102030, parse(text("a").put("color", "#80102030")).root.color);
        assertEquals(HomeLayoutModel.TEXT_MUTED, parse(text("a").put("color", "@textMuted")).root.color);
        assertEquals(HomeLayoutModel.TEXT_COLOR, parse(text("a").put("color", "@futureName")).root.color);
        rejectsRoot(text("a").put("color", "#12345"));
        rejectsRoot(text("a").put("color", "#GG0000"));
        rejectsRoot(text("a").put("color", 255));
        assertNull(parse(node("box").put("background", "@textMuted")).root.background);
        HomeLayoutModel.Fill gradient = parse(node("box").put("background", new JSONObject()
                .put("colors", new JSONArray(Arrays.asList("#00060910", "#D9060910"))).put("angle", 100))).root.background;
        assertEquals(2, gradient.colors.length);
        assertEquals(270, gradient.angle);
        rejectsRoot(node("box").put("background", new JSONObject().put("colors", new JSONArray(Arrays.asList("#000000")))));
        rejectsRoot(node("box").put("background", new JSONObject().put("colors", new JSONArray(Arrays.asList("#000000", "@surface")))));
    }

    @Test public void textFollowsTheSnapshotCharacterRules() throws Exception {
        rejectsRoot(text("line\nbreak"));
        rejectsRoot(text("spoof\u202eed"));
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 201; i++) longText.append('a');
        rejectsRoot(text(longText.toString()));
        rejectsRoot(node("text"));
    }

    @Test public void aRootImageNeedsNoSizeBecauseTheRootFillsTheCanvas() throws Exception {
        HomeLayoutModel layout = parse(node("image").put("src", "content://com.example.genplugin.images/a"));
        assertEquals(HomeLayoutModel.IMAGE, layout.root.type);
    }

    @Test public void theExamplesInTheDeveloperGuideParse() throws Exception {
        java.io.File guide = new java.io.File("../../docs/reference/home-content-development.zh-CN.md");
        org.junit.Assume.assumeTrue(guide.isFile());
        String text = new String(java.nio.file.Files.readAllBytes(guide.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        java.util.regex.Matcher blocks = java.util.regex.Pattern.compile("```json\\n(.*?)```", java.util.regex.Pattern.DOTALL).matcher(text);
        int snapshots = 0, fragments = 0;
        while (blocks.find()) {
            String json = blocks.group(1);
            if (json.contains("\"template\": \"layout\"")) {
                HomeContentModel model = HomeContentModel.parse(json);
                assertFalse(model.empty());
                assertEquals(10, count(model.layout.root));
                snapshots++;
            } else if (json.trim().startsWith("{\"type\"")) {
                HomeLayoutModel layout = parse(with(node("row"), new JSONObject(json)));
                assertEquals("episode-42", layout.actions.get(0).id);
                assertEquals(1.6f, layout.actions.get(0).aspect, 0.0001f);
                fragments++;
            }
        }
        assertEquals(1, snapshots);
        assertEquals(1, fragments);
    }
    private static int count(HomeLayoutModel.Node node) {
        int total = 1;
        for (HomeLayoutModel.Node child : node.children) total += count(child);
        return total;
    }

    // Two rows of cards: a b c above, d under a. Rectangles are {left, top, right, bottom}.
    private static final int[] A = {0, 0, 100, 60}, B = {120, 0, 220, 60}, C = {240, 0, 340, 60}, D = {0, 80, 100, 140};
    private static final List<int[]> CARDS = new ArrayList<>(Arrays.asList(A, B, C, D));

    @Test public void focusMovesToTheNearestNodeInTheSameRowOrColumn() {
        assertEquals(1, HomeLayoutModel.nextFocus(A, CARDS, HomeLayoutModel.GO_RIGHT));
        assertEquals(2, HomeLayoutModel.nextFocus(B, CARDS, HomeLayoutModel.GO_RIGHT));
        assertEquals(0, HomeLayoutModel.nextFocus(B, CARDS, HomeLayoutModel.GO_LEFT));
        assertEquals(3, HomeLayoutModel.nextFocus(A, CARDS, HomeLayoutModel.GO_DOWN));
        assertEquals(0, HomeLayoutModel.nextFocus(D, CARDS, HomeLayoutModel.GO_UP));
    }

    @Test public void focusLeavesTheContentWhereNothingLiesThatWay() {
        assertEquals(-1, HomeLayoutModel.nextFocus(A, CARDS, HomeLayoutModel.GO_LEFT));
        assertEquals(-1, HomeLayoutModel.nextFocus(C, CARDS, HomeLayoutModel.GO_RIGHT));
        assertEquals(-1, HomeLayoutModel.nextFocus(A, CARDS, HomeLayoutModel.GO_UP));
        assertEquals(-1, HomeLayoutModel.nextFocus(D, CARDS, HomeLayoutModel.GO_DOWN));
        assertEquals(-1, HomeLayoutModel.nextFocus(D, CARDS, HomeLayoutModel.GO_LEFT));
    }

    @Test public void aDiagonalNodeIsReachedOnlyWhenNothingIsStraightAhead() {
        // Down from b or c: nothing below them, so the card below and to the side takes focus.
        assertEquals(3, HomeLayoutModel.nextFocus(B, CARDS, HomeLayoutModel.GO_DOWN));
        assertEquals(3, HomeLayoutModel.nextFocus(C, CARDS, HomeLayoutModel.GO_DOWN));
        // Right from d: the nearest card above and to the right.
        assertEquals(1, HomeLayoutModel.nextFocus(D, CARDS, HomeLayoutModel.GO_RIGHT));
        // A card straight ahead beats a nearer diagonal one.
        int[] far = {0, 400, 100, 460}, near = {110, 150, 210, 210};
        assertEquals(0, HomeLayoutModel.nextFocus(D, new ArrayList<>(Arrays.asList(far, near, D)), HomeLayoutModel.GO_DOWN));
    }

    @Test public void twoEquallyNearNodesGoToTheEarlierOneWhateverTheRounding() {
        // A wide card over two halves of one size: rounding made the second half a pixel wider and so a hair nearer.
        int[] wide = {0, 0, 227, 100}, first = {0, 110, 113, 210}, second = {113, 110, 227, 210};
        List<int[]> cards = new ArrayList<>(Arrays.asList(wide, first, second));
        assertEquals(1, HomeLayoutModel.nextFocus(wide, cards, HomeLayoutModel.GO_DOWN));
        // A clearly nearer middle still wins over document order.
        int[] narrow = {150, 0, 227, 100};
        assertEquals(2, HomeLayoutModel.nextFocus(narrow, new ArrayList<>(Arrays.asList(narrow, first, second)), HomeLayoutModel.GO_DOWN));
    }

    @Test public void everyNodeOfAGridIsReachable() {
        List<int[]> grid = new ArrayList<>();
        for (int row = 0; row < 3; row++) for (int column = 0; column < 4; column++)
            grid.add(new int[]{column * 110, row * 70, column * 110 + 100, row * 70 + 60});
        boolean[] seen = new boolean[grid.size()];
        List<Integer> queue = new ArrayList<>(Arrays.asList(0));
        seen[0] = true;
        while (!queue.isEmpty()) {
            int at = queue.remove(0);
            for (int direction = 0; direction < 4; direction++) {
                int next = HomeLayoutModel.nextFocus(grid.get(at), grid, direction);
                if (next >= 0 && !seen[next]) { seen[next] = true; queue.add(next); }
            }
        }
        for (boolean reached : seen) assertTrue(reached);
    }
}
