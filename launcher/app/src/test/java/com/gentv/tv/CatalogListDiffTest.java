package com.gentv.tv;

import androidx.recyclerview.widget.ListUpdateCallback;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CatalogListDiffTest {
    @Test public void wallpaperCatalogInsertsOnlineShelfWithoutRebindingLocalActions() {
        List<String> before = Collections.singletonList("custom");
        List<String> after = Arrays.asList("pictures", "custom");
        Changes changes = new Changes();
        CatalogListDiff.between(before, after, id -> id, String::equals).dispatchUpdatesTo(changes);
        assertEquals(Collections.singletonList("insert 0 1"), changes.events);
        assertEquals(1, CatalogListDiff.position(after, id -> id, "custom", 0));
    }

    @Test public void extensionStatusChangesOnlyRebindTheAffectedRow() {
        List<String> before = Arrays.asList("weather:installed", "music:available", "news:active");
        List<String> after = Arrays.asList("weather:installed", "music:active", "news:active");
        Changes changes = new Changes();
        CatalogListDiff.between(before, after, CatalogListDiffTest::id, String::equals).dispatchUpdatesTo(changes);
        assertEquals(Collections.singletonList("change 1 1"), changes.events);
        assertEquals(1, CatalogListDiff.position(after, CatalogListDiffTest::id, "music", 0));
    }

    @Test public void movingASelectedPosterKeepsItsIdAndSameSubmissionsAreQuiet() {
        List<String> before = Arrays.asList("actions", "first", "second");
        List<String> moved = Arrays.asList("actions", "second", "first");
        assertEquals(1, CatalogListDiff.position(moved, id -> id, "second", 2));
        assertEquals(2, CatalogListDiff.position(moved, id -> id, "deleted", 10));
        Changes changes = new Changes();
        CatalogListDiff.between(moved, new ArrayList<>(moved), id -> id, String::equals).dispatchUpdatesTo(changes);
        assertTrue(changes.events.isEmpty());
    }

    private static String id(String entry) { return entry.substring(0, entry.indexOf(':')); }

    private static final class Changes implements ListUpdateCallback {
        final List<String> events = new ArrayList<>();

        @Override public void onInserted(int position, int count) { events.add("insert " + position + " " + count); }
        @Override public void onRemoved(int position, int count) { events.add("remove " + position + " " + count); }
        @Override public void onMoved(int from, int to) { events.add("move " + from + " " + to); }
        @Override public void onChanged(int position, int count, Object payload) { events.add("change " + position + " " + count); }
    }
}
