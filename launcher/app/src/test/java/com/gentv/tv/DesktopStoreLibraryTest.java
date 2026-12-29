package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class DesktopStoreLibraryTest {
    private static final String APP = "example.tv/.Main";
    private static final String SECOND_ENTRY = "example.tv/.Other";
    private static final String NEIGHBOR = "another.tv/.Main";
    private static final String HIDDEN = "com.gentv.tv/Folder.00000000000000000000000000000001";
    private static final String VISIBLE = "com.gentv.tv/Folder.00000000000000000000000000000002";

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void restoringUnfilesOnlyTheTargetFromHiddenFolders() throws Exception {
        JSONObject state = layout();
        Set<String> keys = new HashSet<>(Arrays.asList(APP, SECOND_ENTRY));
        DesktopStore.changeLibrary(state, "example.tv", true, keys, APP::equals);
        assertEquals(new JSONArray().put(HIDDEN).put(NEIGHBOR).toString(), state.getJSONArray("hidden").toString());
        JSONObject folders = state.getJSONObject("folders");
        assertEquals("Hidden", folders.getJSONObject(HIDDEN).getString("name"));
        assertEquals(new JSONArray().put(NEIGHBOR).toString(), members(folders, HIDDEN).toString());
        assertEquals(new JSONArray().put(SECOND_ENTRY).toString(), members(folders, VISIBLE).toString());
        JSONObject files = state.getJSONObject("files");
        assertTrue(LibraryApps.decode(files.getString("library_apps.txt")).contains("example.tv"));
        assertFalse(LibraryApps.decode(files.getString("library_home_removed.txt")).contains("example.tv"));
        assertFalse(SystemFolder.Choices.of(state).collects(APP, false, false));
    }

    @Test public void restoringTheLastMemberLeavesAnEmptyHiddenFolder() throws Exception {
        JSONObject state = layout();
        JSONObject folders = state.getJSONObject("folders");
        folders.getJSONObject(HIDDEN).put("apps", new JSONArray().put(APP));
        DesktopStore.changeLibrary(state, "example.tv", true, Collections.singleton(APP), key -> false);
        assertEquals(0, members(folders, HIDDEN).length());
        assertEquals(HIDDEN, state.getJSONArray("hidden").getString(0));
    }

    @Test public void duplicateRestoreLeavesRevisionAndUndoSnapshotIntact() throws Exception {
        JSONObject previous = layout();
        JSONObject before = new JSONObject(previous.toString());
        DesktopStore.changeLibrary(before, "example.tv", true, Collections.singleton(APP), key -> false);
        before.put("revision", 8).put("previous", previous);
        JSONObject repeated = new JSONObject(before.toString());
        JSONObject folders = repeated.getJSONObject("folders");
        JSONObject hidden = folders.getJSONObject(HIDDEN);
        // Map ordering is immaterial, including when restored JSON has been serialized on another platform.
        folders.put(HIDDEN, new JSONObject().put("apps", hidden.getJSONArray("apps")).put("name", "Hidden"));
        DesktopStore.changeLibrary(repeated, "example.tv", true, Collections.singleton(APP), key -> false);
        JSONObject undo = repeated.getJSONObject("previous");

        DesktopStore.commit(temp.getRoot(), before, repeated, false);

        assertEquals(8, repeated.getInt("revision"));
        assertSame(undo, repeated.getJSONObject("previous"));
        assertEquals(APP, members(undo.getJSONObject("folders"), HIDDEN).getString(0));
        assertFalse(new File(temp.getRoot(), "desktop-state.json").exists());
    }

    private static JSONObject layout() throws Exception {
        JSONObject hidden = new JSONObject().put("name", "Hidden").put("apps", new JSONArray().put(APP).put(NEIGHBOR));
        JSONObject visible = new JSONObject().put("name", "Visible").put("apps", new JSONArray().put(SECOND_ENTRY));
        JSONObject files = new JSONObject().put("library_home_removed.txt", "example.tv\n");
        return new JSONObject().put("revision", 7).put("files", files)
                .put("hidden", new JSONArray().put(HIDDEN).put(APP).put(NEIGHBOR))
                .put("folders", new JSONObject().put(HIDDEN, hidden).put(VISIBLE, visible));
    }

    private static JSONArray members(JSONObject folders, String key) throws Exception {
        return folders.getJSONObject(key).getJSONArray("apps");
    }
}
