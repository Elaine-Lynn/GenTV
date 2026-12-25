package com.gentv.tv;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.gentv.tv.InputShelfSnapshot.Kind;
import static com.gentv.tv.InputShelfSnapshot.State;
import static org.junit.Assert.*;

public class InputShelfSnapshotTest {
    @Test public void mapsOnlyKnownInputStates() {
        assertEquals(State.CONNECTED, State.fromInputState(0));
        assertEquals(State.STANDBY, State.fromInputState(1));
        assertEquals(State.DISCONNECTED, State.fromInputState(2));
        assertEquals(State.NONE, State.fromInputState(-1));
        assertEquals(State.NONE, State.fromInputState(30));
    }

    @Test public void ordersHdmiBeforeAvAndPreservesCustomNames() {
        List<InputShelfSnapshot.Card> cards = hardware(
                port("av", null, "AV", null, Kind.AV, 2, false),
                port("two", null, "HDMI 2", "MacBook Pro&COMPUTER", Kind.HDMI, 1, false),
                port("one", null, "1", " HDMI 1 ", Kind.HDMI, 0, false));
        assertEquals(Arrays.asList("one", "two", "av"), ids(cards));
        assertEquals("HDMI 1", cards.get(0).title);
        assertNull(cards.get(0).subtitle);
        assertEquals("💻 MacBook Pro", cards.get(1).subtitle);
        assertEquals(Kind.AV, cards.get(2).kind);
        assertEquals(State.DISCONNECTED, cards.get(2).state);
        assertEquals(1, new InputShelfSnapshot(cards).connectedCount());
    }

    @Test public void cecReplacesPortAndRoutesToTheIndividualDevice() {
        List<String> opened = new ArrayList<>();
        List<InputShelfSnapshot.Card> cards = InputShelfSnapshot.hardwareCards(Arrays.asList(
                port("port", null, "HDMI 1", "Console&GAME_CONSOLE", Kind.HDMI, 1, false),
                port("box", "port", "Media box", "Apple TV 4K", Kind.HDMI, 0, false),
                port("console", "port", "Switch", null, Kind.HDMI, 1, false)), opened::add);
        assertEquals(Arrays.asList("box", "console"), ids(cards));
        assertEquals("HDMI 1", cards.get(0).title);
        assertEquals("Apple TV 4K", cards.get(0).subtitle);
        assertEquals("🎮 Console", cards.get(1).subtitle);
        assertEquals("port", cards.get(1).slot);
        assertEquals(State.CONNECTED, cards.get(0).state);
        assertEquals(State.STANDBY, cards.get(1).state);
        cards.get(0).action.run();
        cards.get(1).action.run();
        assertEquals(Arrays.asList("box", "console"), opened);
    }

    @Test public void ignoresHiddenPortsAndChildrenAndKeepsOrphanedDevice() {
        List<InputShelfSnapshot.Card> cards = hardware(
                port("excluded", null, "HDMI 1", null, Kind.HDMI, 2, true),
                port("child", "excluded", "CEC child", null, Kind.HDMI, 0, false),
                port("visible", null, "HDMI 2", null, Kind.HDMI, 0, false),
                port("hidden-child", "visible", "Hidden", null, Kind.HDMI, 0, true),
                port("orphan", "missing", "HDMI 3", null, Kind.HDMI, 1, false));
        assertEquals(Arrays.asList("visible", "orphan"), ids(cards));
    }

    @Test public void fallsBackToDeviceLabelWhenCecCustomNameDuplicatesPort() {
        List<InputShelfSnapshot.Card> cards = hardware(
                port("port", null, "HDMI 1", "HDMI 1", Kind.HDMI, 0, false),
                port("cec", "port", "Game console", null, Kind.HDMI, 0, false));
        assertEquals("Game console", cards.get(0).subtitle);
    }

    @Test public void suppressesAlwaysConnectedHdmiAndAnalogReadings() {
        List<InputShelfSnapshot.Card> cards = hardware(
                port("one", null, "HDMI 1", null, Kind.HDMI, 0, false),
                port("two", null, "HDMI 2", null, Kind.HDMI, 0, false),
                port("av", null, "AV", null, Kind.AV, 0, false));
        assertEquals(State.NONE, cards.get(0).state);
        assertEquals(State.NONE, cards.get(1).state);
        assertEquals(State.NONE, cards.get(2).state);
        assertFalse(cards.get(0).folds);
        assertTrue(cards.get(2).folds);
        assertEquals(0, new InputShelfSnapshot(cards).connectedCount());
    }

    @Test public void foldKeepsConnectedAndUnknownHdmiThenResolvesFirstExpandedPort() {
        List<InputShelfSnapshot.Card> cards = hardware(
                port("one", null, "HDMI 1", null, Kind.HDMI, 1, false),
                port("two", null, "HDMI 2", null, Kind.HDMI, 0, false),
                port("three", null, "HDMI 3", null, Kind.HDMI, -1, false),
                port("av", null, "AV", null, Kind.AV, 2, false));
        cards.add(InputShelfSnapshot.Card.action("live-tv", Kind.TV, "Live TV", () -> {}));
        InputShelfSnapshot snapshot = new InputShelfSnapshot(cards);
        List<InputShelfSnapshot.Card> collapsed = snapshot.visibleCards(true, "More inputs");
        List<InputShelfSnapshot.Card> expanded = snapshot.visibleCards(false, "More inputs");
        assertEquals(Arrays.asList("two", "three", InputShelfSnapshot.MORE_ID, "action:live-tv"), ids(collapsed));
        assertEquals(State.NONE, collapsed.get(2).state);
        assertEquals(Arrays.asList("one", "two", "three", "av", "action:live-tv"), ids(expanded));
        assertEquals(0, InputShelfSnapshot.focusedPosition(collapsed, expanded, snapshot.firstFoldedId()));
    }

    @Test public void allFoldedStillOffersMoreAndEmptySnapshotDoesNot() {
        InputShelfSnapshot folded = new InputShelfSnapshot(hardware(
                port("one", null, "HDMI 1", null, Kind.HDMI, 2, false)));
        assertFalse(folded.isEmpty());
        assertEquals(Collections.singletonList(InputShelfSnapshot.MORE_ID), ids(folded.visibleCards(true, "More")));
        assertEquals("one", folded.firstFoldedId());
        InputShelfSnapshot empty = new InputShelfSnapshot(Collections.emptyList());
        assertTrue(empty.isEmpty());
        assertNull(empty.firstFoldedId());
        assertTrue(empty.visibleCards(true, "More").isEmpty());
        assertEquals(-1, InputShelfSnapshot.focusedPosition(folded.visibleCards(false, "More"),
                empty.visibleCards(false, "More"), "one"));
    }

    @Test public void snapshotListIsIsolatedAndDetectsCardStateChanges() {
        List<InputShelfSnapshot.Card> cards = hardware(port("one", null, "HDMI 1", "TV", Kind.HDMI, 0, false));
        InputShelfSnapshot snapshot = new InputShelfSnapshot(cards);
        InputShelfSnapshot.Card connected = cards.remove(0);
        InputShelfSnapshot.Card disconnected =
                hardware(port("one", null, "HDMI 1", "TV", Kind.HDMI, 2, false)).get(0);
        assertEquals(1, snapshot.visibleCards(false, "More").size());
        assertEquals(connected.id, disconnected.id);
        assertFalse(connected.sameAppearance(disconnected));
        assertTrue(connected.sameAppearance(snapshot.visibleCards(false, "More").get(0)));
    }

    @Test public void hotplugPreservesIdAfterInsertionAndFallsBackToSamePortOnCecRemoval() {
        InputShelfSnapshot.Port port = port("first", null, "HDMI 1", null, Kind.HDMI, 1, false);
        InputShelfSnapshot.Port cec = port("cec", "first", "Apple TV", null, Kind.HDMI, 0, false);
        InputShelfSnapshot.Port next = port("next", null, "HDMI 2", null, Kind.HDMI, 2, false);
        InputShelfSnapshot.Port added = port("added", null, "HDMI 0", null, Kind.HDMI, 0, false);
        List<InputShelfSnapshot.Card> before = hardware(port, cec, next);
        assertEquals(2, InputShelfSnapshot.focusedPosition(before, hardware(added, port, cec, next), "next"));
        assertEquals(1, InputShelfSnapshot.focusedPosition(before, hardware(added, port, next), "cec"));
        assertEquals(0, InputShelfSnapshot.focusedPosition(before, hardware(port), "next"));
        assertEquals(0, InputShelfSnapshot.focusedPosition(Collections.emptyList(), before, null));
    }

    @Test public void dismissRestoresEntryBeforeFallbackAndSkipsMissingOrUnfocusableViews() {
        List<String> requested = new ArrayList<>();
        InputShelfSnapshot.restoreEntryFocus(view -> {
            requested.add(view);
            return true;
        }, "entry", "input-pill", "settings");
        assertEquals(Collections.singletonList("entry"), requested);
        requested.clear();
        InputShelfSnapshot.restoreEntryFocus(view -> {
            requested.add(view);
            return "settings".equals(view);
        }, "removed-entry", null, "hidden-input-pill", "settings", "unused");
        assertEquals(Arrays.asList("removed-entry", "hidden-input-pill", "settings"), requested);
    }

    @Test public void identifiesHuaweiAndHonorAcrossAllBuildProperties() {
        String[] identifiers = {"Huawei", "honor", "OSCA-550", "osca", "HiSilicon HongHu", "HarmonyOS"};
        for (String identifier : identifiers) {
            for (int i = 0; i < 6; i++) {
                String[] properties = new String[6];
                properties[i] = identifier;
                assertTrue(identifier + " at property " + i, InputShelfSnapshot.isHuaweiTv(properties));
            }
        }
        assertFalse(InputShelfSnapshot.isHuaweiTv(null, "", "Hisense", "TCL", "Amlogic", "OscarBox"));
    }

    private static List<InputShelfSnapshot.Card> hardware(InputShelfSnapshot.Port... ports) {
        return InputShelfSnapshot.hardwareCards(Arrays.asList(ports), id -> {});
    }

    private static InputShelfSnapshot.Port port(String id, String parent, String label, String custom,
            Kind kind, int state, boolean hidden) {
        return new InputShelfSnapshot.Port(id, parent, label, custom, kind, state, hidden);
    }

    private static List<String> ids(List<InputShelfSnapshot.Card> cards) {
        List<String> result = new ArrayList<>();
        for (InputShelfSnapshot.Card card : cards) result.add(card.id);
        return result;
    }
}
