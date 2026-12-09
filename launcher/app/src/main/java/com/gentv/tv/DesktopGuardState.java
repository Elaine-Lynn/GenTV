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
}
