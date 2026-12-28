package com.gentv.tv;

/** The offered values are ordered as shown, which can be ascending or descending. */
final class SettingsStepper {
    private final int[] options;
    private int value;

    SettingsStepper(int value, int[] options) {
        this.value = value;
        this.options = options;
    }

    int value() { return value; }

    int size() { return options.length; }

    int index() {
        for (int i = 0; i < options.length; i++) {
            if (options[i] == value) return i;
        }
        return -1;
    }

    boolean canStep(int direction) { return next(direction) >= 0; }

    boolean step(int direction, boolean wrap) {
        int next = next(direction);
        if (next < 0 && !wrap) return false;
        int choice = options[next < 0 ? 0 : next];
        if (value == choice) return false;
        value = choice;
        return true;
    }

    private int next(int direction) {
        int order = options[0] < options[options.length - 1] ? 1 : -1;
        int from = direction > 0 ? 0 : options.length - 1;
        for (int i = from; i >= 0 && i < options.length; i += direction) {
            // Themes and legacy preferences may supply a value outside the four or five offered stops.
            if (direction * order > 0 ? options[i] > value : options[i] < value) return i;
        }
        return -1;
    }
}
