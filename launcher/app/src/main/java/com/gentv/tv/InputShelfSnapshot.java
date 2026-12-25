package com.gentv.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Input cards and focus rules shared by the first scan, rescan and hotplug updates. */
final class InputShelfSnapshot {
    private static final Pattern HUAWEI_TV = Pattern.compile(
            "HUAWEI|HONOR|(?:^|[^A-Z0-9]|HW)OSCA(?=$|[^A-Z])|HONGHU|HARMONYOS");
    static final String MORE_ID = "action:more";

    enum Kind { HDMI, AV, TV, ACTION }

    enum State {
        NONE, CONNECTED, STANDBY, DISCONNECTED;

        static State fromInputState(int state) {
            // TvInputManager's public states. Keep the model usable without the API 21 service.
            switch (state) {
                case 0: return CONNECTED;
                case 1: return STANDBY;
                case 2: return DISCONNECTED;
                default: return NONE;
            }
        }
    }

    static final class Port {
        final String id, parentId, label, customLabel;
        final Kind kind;
        final int state;
        final boolean hidden;

        Port(String id, String parentId, String label, String customLabel, Kind kind, int state, boolean hidden) {
            this.id = id;
            this.parentId = parentId;
            this.label = label == null ? id : label;
            this.customLabel = InputNames.tidy(customLabel);
            this.kind = kind;
            this.state = state;
            this.hidden = hidden;
        }
    }

    static final class Card {
        final String id, slot, title, subtitle;
        final Kind kind;
        final State state;
        final boolean folds;
        final Runnable action;

        Card(String id, String slot, Kind kind, String title, String subtitle, State state, boolean folds,
                Runnable action) {
            this.id = id;
            this.slot = slot;
            this.kind = kind;
            this.title = title;
            this.subtitle = subtitle == null || subtitle.trim().isEmpty() || title.equalsIgnoreCase(subtitle.trim())
                    ? null : subtitle.trim();
            this.state = state;
            this.folds = folds;
            this.action = action;
        }

        static Card action(String id, Kind kind, String title, Runnable action) {
            return new Card("action:" + id, "action:" + id, kind, title, null, State.NONE, false, action);
        }

        static Card port(String id, Kind kind, String title, int state, Runnable action) {
            return new Card(id, id, kind, title, null, State.fromInputState(state),
                    InputFold.folds(kind == Kind.HDMI, state), action);
        }

        boolean sameAppearance(Card other) {
            return kind == other.kind && state == other.state && title.equals(other.title)
                    && (subtitle == null ? other.subtitle == null : subtitle.equals(other.subtitle));
        }
    }

    private final List<Card> cards;

    InputShelfSnapshot(List<Card> cards) {
        this.cards = Collections.unmodifiableList(new ArrayList<>(cards));
    }

    boolean isEmpty() {
        return cards.isEmpty();
    }

    int connectedCount() {
        int count = 0;
        for (Card card : cards) if (card.state == State.CONNECTED) count++;
        return count;
    }

    List<Card> visibleCards(boolean collapse, String moreTitle) {
        if (!collapse) return cards;
        List<Card> visible = new ArrayList<>(cards.size());
        boolean folded = false;
        for (Card card : cards) {
            if (card.folds) {
                folded = true;
            } else {
                // Live TV follows the port list and its optional More card.
                if (folded && card.id.equals("action:live-tv")) {
                    visible.add(Card.action("more", Kind.ACTION, moreTitle, null));
                    folded = false;
                }
                visible.add(card);
            }
        }
        if (folded) visible.add(Card.action("more", Kind.ACTION, moreTitle, null));
        return visible;
    }

    String firstFoldedId() {
        for (Card card : cards) if (card.folds) return card.id;
        return null;
    }

    static List<Card> hardwareCards(List<Port> listed, Consumer<String> openInput) {
        List<Port> ports = new ArrayList<>(listed);
        Collections.sort(ports, (a, b) -> {
            if ((a.kind == Kind.HDMI) != (b.kind == Kind.HDMI)) return a.kind == Kind.HDMI ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });

        Set<String> ids = new HashSet<>();
        for (Port port : ports) ids.add(port.id);
        Map<String, List<Port>> children = new HashMap<>();
        int hdmiPorts = 0, connectedPorts = 0;
        for (Port port : ports) {
            if (ids.contains(port.parentId)) {
                if (!port.hidden) {
                    List<Port> siblings = children.get(port.parentId);
                    if (siblings == null) children.put(port.parentId, siblings = new ArrayList<>());
                    siblings.add(port);
                }
            } else if (port.kind == Kind.HDMI) {
                hdmiPorts++;
                if (port.state == 0) connectedPorts++;
            }
        }

        // Several firmwares report every port connected all the time.
        boolean unreliableHdmi = hdmiPorts > 1 && hdmiPorts == connectedPorts;
        List<Card> result = new ArrayList<>();
        for (Port port : ports) {
            if (port.hidden || ids.contains(port.parentId)) continue;
            String title = port.kind == Kind.HDMI && !port.label.toUpperCase(Locale.ROOT).contains("HDMI")
                    ? "HDMI " + port.label : port.label;
            List<Port> devices = children.get(port.id);
            if (devices == null) {
                result.add(hardwareCard(port, port.id, port.kind, title, port.customLabel, unreliableHdmi, openInput));
            } else {
                for (Port device : devices) {
                    String name = device.customLabel;
                    if (name == null) name = port.customLabel;
                    if (name == null || title.equalsIgnoreCase(name)) name = InputNames.tidy(device.label);
                    result.add(hardwareCard(device, port.id, port.kind, title, name, unreliableHdmi, openInput));
                }
            }
        }
        return result;
    }

    private static Card hardwareCard(Port port, String slot, Kind kind, String title, String subtitle,
            boolean unreliableHdmi, Consumer<String> openInput) {
        boolean hdmi = kind == Kind.HDMI;
        // Analog jacks cannot reliably detect a cable and can report connected permanently.
        int state = (hdmi && unreliableHdmi) || (!hdmi && port.state == 0) ? -1 : port.state;
        return new Card(port.id, slot, kind, title, subtitle, State.fromInputState(state),
                InputFold.folds(hdmi, state), () -> openInput.accept(port.id));
    }

    static int focusedPosition(List<Card> previous, List<Card> next, String id) {
        if (next.isEmpty()) return -1;
        int position = positionOf(next, id);
        if (position >= 0) return position;
        int old = positionOf(previous, id);
        if (old < 0) return 0;
        String slot = previous.get(old).slot;
        for (int i = 0; i < next.size(); i++) if (next.get(i).slot.equals(slot)) return i;
        return Math.min(old, next.size() - 1);
    }

    private static int positionOf(List<Card> cards, String id) {
        for (int i = 0; i < cards.size(); i++) if (cards.get(i).id.equals(id)) return i;
        return -1;
    }

    @SafeVarargs
    static <T> void restoreEntryFocus(Predicate<T> request, T... targets) {
        for (T target : targets) if (target != null && request.test(target)) return;
    }

    static boolean isHuaweiTv(String... properties) {
        for (String property : properties) {
            if (property != null && HUAWEI_TV.matcher(property.toUpperCase(Locale.ROOT)).find()) return true;
        }
        return false;
    }
}
