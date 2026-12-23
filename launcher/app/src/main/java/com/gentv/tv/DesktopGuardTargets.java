package com.gentv.tv;

import android.content.ComponentName;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** The screens the guard returns from, split by when they count (DesktopGuard.homeTargets finds them). */
final class DesktopGuardTargets {
    static final DesktopGuardTargets NONE = new DesktopGuardTargets(Collections.emptySet(), Collections.emptySet(),
            Collections.emptySet(), null, false);

    private final Set<ComponentName> always, atBoot, limited;
    /** Android's "choose a Home" screen while no launcher is the default; null once one is. */
    private final ComponentName chooser;
    private final boolean rival;

    DesktopGuardTargets(Set<ComponentName> always, Set<ComponentName> atBoot, Set<ComponentName> limited,
                        ComponentName chooser, boolean rival) {
        this.always = new HashSet<>(always);
        this.atBoot = new HashSet<>(atBoot);
        this.limited = new HashSet<>(limited);
        this.chooser = chooser;
        this.rival = rival;
    }

    boolean isEmpty() { return always.isEmpty() && atBoot.isEmpty() && chooser == null; }

    /** No launcher is the default: Android answers every Home press with its chooser. */
    boolean choosing() { return chooser != null; }

    /** The same while another launcher's own guard is running and answers the chooser too. */
    boolean contested() { return rival && chooser != null; }

    /** Any other app's Home, whether or not the guard returns from it right now. */
    boolean isHome(ComponentName component) { return always.contains(component) || atBoot.contains(component); }

    /**
     * Returned from only a few times in a row (DesktopGuardPatience): a launcher the owner installed, which may have a
     * guard of its own, and Coocaa's Home, over which the firmware refuses to open other apps from the background.
     */
    boolean isLimited(ComponentName component) { return limited.contains(component); }

    /** untouchedBoot: the TV has just started and nobody has pressed a key, so nobody chose what is on screen. */
    boolean contains(ComponentName component, boolean untouchedBoot) {
        return always.contains(component)
                || untouchedBoot && (atBoot.contains(component) || component.equals(chooser));
    }
}
