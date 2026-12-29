package com.gentv.tv;

import java.util.ArrayList;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SystemFolderTest {
    private static final String APP = "com.ktcp.video/.MainActivity";
    private static final String OTHER = "com.example.tools/com.example.tools.Main";
    private static final long DAY = 24L * 60 * 60 * 1000;

    @Test public void byDefaultEverySystemAppButDockAppsIsCollected() {
        SystemFolder.Choices choices = new SystemFolder.Choices();
        assertTrue(choices.collects(APP, false, false));
        assertFalse(choices.collects(APP, true, false));
        // Content apps only stay out on a new install.
        assertTrue(choices.collects(APP, false, true));
    }

    @Test public void aNewInstallKeepsContentAppsOnHome() {
        SystemFolder.Choices choices = new SystemFolder.Choices();
        choices.smart = true;
        assertFalse(choices.collects(APP, false, true));
        assertTrue(choices.collects(OTHER, false, false));
    }

    @Test public void theOwnersChoiceWinsOverEveryRule() {
        SystemFolder.Choices choices = new SystemFolder.Choices();
        choices.smart = true;
        choices.showOnHome(OTHER);
        assertFalse(choices.collects(OTHER, false, false));
        // Put back: even a dock app or a content app goes into the folder.
        choices.collect(APP);
        assertTrue(choices.collects(APP, true, true));
        // And out again: the last choice is the one that counts.
        choices.showOnHome(APP);
        assertFalse(choices.collects(APP, false, false));
        assertFalse(choices.in.contains(APP));
    }

    @Test public void offCollectsNothing() {
        SystemFolder.Choices choices = new SystemFolder.Choices();
        choices.collect(APP);
        choices.off = true;
        assertFalse(choices.collects(APP, false, false));
    }

    @Test public void choicesSurviveTheDesktopState() throws Exception {
        SystemFolder.Choices choices = new SystemFolder.Choices();
        choices.placed = true;
        choices.smart = true;
        choices.showOnHome(APP);
        choices.collect(OTHER);
        JSONObject state = new JSONObject().put(SystemFolder.FIELD, choices.json());
        SystemFolder.Choices read = SystemFolder.Choices.of(new JSONObject(state.toString()));
        assertTrue(read.placed);
        assertTrue(read.smart);
        assertFalse(read.off);
        assertEquals(Collections.singletonList(APP), new ArrayList<>(read.out));
        assertEquals(Collections.singletonList(OTHER), new ArrayList<>(read.in));
    }

    @Test public void anOlderOrBrokenStateReadsAsTheDefaults() throws Exception {
        SystemFolder.Choices none = SystemFolder.Choices.of(new JSONObject());
        assertFalse(none.off || none.placed || none.smart);
        JSONObject broken = new JSONObject().put(SystemFolder.FIELD, new JSONObject()
                .put("out", new JSONArray().put("not a component").put(APP).put(7))
                .put("in", new JSONArray().put(APP)));
        SystemFolder.Choices read = SystemFolder.Choices.of(broken);
        assertEquals(Collections.singletonList(APP), new ArrayList<>(read.out));
        // An app in both reads as on Home, never as both.
        assertTrue(read.in.isEmpty());
        assertTrue(SystemFolder.Choices.of(null).out.isEmpty());
    }

    @Test public void leavingFoldersTakesTheAppOutOfEveryUserFolder() throws Exception {
        JSONObject state = new JSONObject().put("folders", new JSONObject()
                .put("com.gentv.tv/Folder.0123456789abcdef0123456789abcdef", new JSONObject().put("name", "Video")
                        .put("apps", new JSONArray().put(APP).put(OTHER))));
        SystemFolder.leaveFolders(state, APP);
        JSONArray apps = state.getJSONObject("folders").getJSONObject("com.gentv.tv/Folder.0123456789abcdef0123456789abcdef").getJSONArray("apps");
        assertEquals(1, apps.length());
        assertEquals(OTHER, apps.getString(0));
        SystemFolder.leaveFolders(new JSONObject(), APP);   // no folders: nothing to do
    }

    @Test public void threeOpensInAWeekMakeAnAppFrequent() {
        long now = 100 * DAY;
        String opens = SystemFolder.encode(Arrays.asList(now - 6 * DAY, now - 2 * DAY, now - DAY));
        assertTrue(SystemFolder.frequent(SystemFolder.recent(opens, now)));
        // One of them more than a week ago: not yet.
        String old = SystemFolder.encode(Arrays.asList(now - 8 * DAY, now - 2 * DAY, now - DAY));
        assertFalse(SystemFolder.frequent(SystemFolder.recent(old, now)));
    }

    @Test public void recentOpensKeepOnlyTheLastFewAndDropJunk() {
        long now = 100 * DAY;
        List<Long> opens = SystemFolder.recent("1," + (now - 4) + ",x," + (now - 3) + "," + (now + 5) + "," + (now - 2) + "," + (now - 1), now);
        assertEquals(Arrays.asList(now - 3, now - 2, now - 1), opens);
        assertTrue(SystemFolder.recent("", now).isEmpty());
        assertTrue(SystemFolder.recent(null, now).isEmpty());
    }

    @Test public void keysAreComponentsOnly() {
        assertTrue(SystemFolder.validKey(APP));
        assertTrue(SystemFolder.validKey("com.gentv.tv/SystemFolder"));
        assertFalse(SystemFolder.validKey("ktcp"));
        assertFalse(SystemFolder.validKey(null));
    }
}
