package com.gentv.tv;

/** A saved switch and an allowed listener are not evidence that either service is bound. */
final class DesktopGuardState {
    enum Status { OFF, NEED_SERVICE, STARTING, BASIC, NEED_RECOVERY, CONNECTING, READY }
    enum Step { NONE, ACCESSIBILITY, REPAIR, NOTIFICATION, USAGE }

    static Status status(boolean enabled, boolean serviceEnabled, boolean serviceBound, boolean repair,
                         boolean recoverySupported, boolean listenerAllowed, boolean listenerConnected) {
        if (!enabled) return Status.OFF;
        if (!serviceBound) return serviceEnabled || repair ? Status.STARTING : Status.NEED_SERVICE;
        if (!repair || !recoverySupported) return Status.BASIC;
        if (!listenerAllowed) return Status.NEED_RECOVERY;
        return listenerConnected ? Status.READY : Status.CONNECTING;
    }

    static Step nextStep(boolean enabled, boolean serviceBound, boolean repair, boolean supported, boolean listenerAllowed) {
        if (!enabled) return supported && !listenerAllowed ? Step.NOTIFICATION : Step.NONE;
        if (!serviceBound && !repair) return Step.ACCESSIBILITY;
        if (!repair) return Step.REPAIR;
        return supported && !listenerAllowed ? Step.NOTIFICATION : Step.NONE;
    }

    static boolean releaseService(boolean owned, boolean neededElsewhere) { return owned && !neededElsewhere; }
}
