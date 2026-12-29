package com.gentv.tv;

/** A saved switch and an allowed listener are not evidence that either service is bound. */
final class DesktopGuardState {
    enum Status { OFF, NEED_SERVICE, STARTING, BASIC, NEED_RECOVERY, CONNECTING, READY }
    enum Step { NONE, ACCESSIBILITY, REPAIR, NOTIFICATION, CONNECTION, USAGE }

    static Status status(boolean enabled, boolean serviceEnabled, boolean serviceBound, boolean repair,
                         boolean recoverySupported, boolean listenerAllowed, boolean listenerConnected) {
        if (!enabled) return Status.OFF;
        if (!serviceBound) return serviceEnabled || repair ? Status.STARTING : Status.NEED_SERVICE;
        if (!repair || !recoverySupported) return Status.BASIC;
        if (!listenerAllowed) return Status.NEED_RECOVERY;
        return listenerConnected ? Status.READY : Status.CONNECTING;
    }

    static Step nextStep(boolean enabled, boolean serviceBound, boolean repair, boolean supported,
                         boolean listenerAllowed, boolean listenerConnected) {
        if (!enabled) return Step.NONE;
        if (!serviceBound) return Step.ACCESSIBILITY;
        if (!supported) return Step.NONE;
        if (!repair) return Step.REPAIR;
        if (!listenerAllowed) return Step.NOTIFICATION;
        return listenerConnected ? Step.NONE : Step.CONNECTION;
    }

    static boolean releaseService(boolean owned, boolean neededElsewhere) { return owned && !neededElsewhere; }

    /** Fixed analytics token for the guard's readiness state (see docs/analytics-events.md). */
    static String statusKey(Status status, boolean needUsage) {
        if (status == null) return "off";
        switch (status) {
            case OFF: return "off";
            case NEED_SERVICE: return "need_service";
            case STARTING: return "starting";
            case BASIC: return "basic";
            case NEED_RECOVERY: return "need_recovery";
            case CONNECTING: return "connecting";
            case READY: return needUsage ? "need_usage" : "ready";
            default: return "off";
        }
    }

    /** Fixed analytics token for the next permission setup step. */
    static String stepKey(Step step) {
        if (step == null) return "none";
        switch (step) {
            case ACCESSIBILITY: return "accessibility";
            case REPAIR: return "repair";
            case NOTIFICATION: return "notification";
            case CONNECTION: return "connection";
            case USAGE: return "usage";
            case NONE:
            default: return "none";
        }
    }

    /** Fixed analytics token for local ADB guard setup outcomes. */
    static String adbResultKey(HomeKeyLocalAdb.Result result) {
        if (result == null) return "fail";
        switch (result) {
            case CONNECTED: return "ok";
            case UNAVAILABLE: return "unavailable";
            case UNBOUND: return "unbound";
            case FAILED:
            default: return "fail";
        }
    }

    /** Fixed analytics token for rival guard conflict resolution outcomes. */
    static String conflictResultKey(HomeGuardConflict.Result result) {
        if (result == null) return "fail";
        switch (result) {
            case DONE: return "ok";
            case ALREADY_OFF: return "already_off";
            case UNAVAILABLE: return "unavailable";
            case FAILED:
            default: return "fail";
        }
    }
}
