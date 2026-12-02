package com.gentv.tv;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopGuardRecoveryTest {
    private static final class Job {
        final Runnable action; final long at;
        Job(Runnable action, long at) { this.action = action; this.at = at; }
    }
    private static final class Queue implements DesktopGuardRecovery.Queue {
        long now;
        final List<Job> jobs = new ArrayList<>();
        public void post(Runnable work, long delay) { jobs.add(new Job(work, now + delay)); }
        public void cancel(Runnable work) { jobs.removeIf(job -> job.action == work); }
        void next() {
            jobs.sort(Comparator.comparingLong(job -> job.at));
            Job job = jobs.remove(0); now = job.at; job.action.run();
        }
        void drain() { for (int i = 0; !jobs.isEmpty() && i < 50; i++) next(); assertTrue(jobs.isEmpty()); }
    }
    private static final class Tv implements DesktopGuardRecovery.Platform {
        boolean enabled = true, unlocked = true, interactive = true, bound, bindsOnEnsure, shared;
        int ensures, removes, adds, cancelled;
        public boolean enabled() { return enabled; }
        public boolean unlocked() { return unlocked; }
        public boolean interactive() { return interactive; }
        public boolean bound() { return bound; }
        public void ensure() { ensures++; if (bindsOnEnsure) bound = true; }
        public boolean canRebind() { return true; }
        public boolean remove() { removes++; return true; }
        public void add() { adds++; }
        public void cancelledRebind() { cancelled++; if (shared) adds++; }
    }
    @Test public void finiteRecoveryCanRestartAfterItsWindowExpires() {
        Queue q = new Queue(); Tv tv = new Tv(); DesktopGuardRecovery loop = new DesktopGuardRecovery(q, tv);
        loop.start(); q.drain();
        assertFalse(loop.active()); assertEquals(6, tv.ensures);
        tv.bindsOnEnsure = true;
        loop.start(); q.drain();
        assertFalse(loop.active()); assertTrue(tv.bound); assertEquals(7, tv.ensures);
    }
    @Test public void closingCancelsDelayedReAddAndInvalidatesAlreadyDequeuedWork() {
        Queue q = new Queue(); Tv tv = new Tv(); DesktopGuardRecovery loop = new DesktopGuardRecovery(q, tv);
        loop.start(); q.next(); q.next(); q.next();
        assertEquals(1, tv.removes);
        Runnable stale = q.jobs.stream().min(Comparator.comparingLong(job -> job.at)).get().action;
        tv.enabled = false; loop.stop(); stale.run(); q.drain();
        assertEquals(0, tv.adds); assertEquals(1, tv.cancelled); assertFalse(loop.active());
    }
    @Test public void cancellingARebindRestoresAHelperNeededByOtherFeatures() {
        Queue q = new Queue(); Tv tv = new Tv(); tv.shared = true;
        DesktopGuardRecovery loop = new DesktopGuardRecovery(q, tv);
        loop.start(); q.next(); q.next(); q.next();
        tv.enabled = false; loop.stop(); q.drain();
        assertEquals(1, tv.adds); assertEquals(1, tv.cancelled);
    }
    @Test public void restartingInvalidatesThePreviousSession() {
        Queue q = new Queue(); Tv tv = new Tv(); DesktopGuardRecovery loop = new DesktopGuardRecovery(q, tv);
        loop.start(); Runnable stale = q.jobs.get(0).action;
        loop.start(); stale.run();
        assertEquals(0, tv.ensures);
        tv.bindsOnEnsure = true; q.drain(); assertEquals(1, tv.ensures);
    }
    @Test public void waitsForUnlockWithoutTouchingCredentialSettings() {
        Queue q = new Queue(); Tv tv = new Tv(); tv.unlocked = false;
        DesktopGuardRecovery loop = new DesktopGuardRecovery(q, tv);
        loop.start(); q.next(); assertEquals(0, tv.ensures); assertTrue(loop.active());
        tv.unlocked = true; tv.bindsOnEnsure = true; q.drain(); assertTrue(tv.bound);
    }
    @Test public void neverRebindsDuringStandbyOrAfterTurningOff() {
        Queue q = new Queue(); Tv tv = new Tv(); tv.interactive = false;
        DesktopGuardRecovery loop = new DesktopGuardRecovery(q, tv);
        loop.start(); q.drain(); assertEquals(0, tv.removes); assertEquals(0, tv.adds);
        tv.enabled = false; int before = tv.ensures;
        loop.start(); q.drain(); assertEquals(before, tv.ensures);
    }
    @Test public void aServiceThatBindsDuringEnsureIsNotImmediatelyUnboundAgain() {
        Queue q = new Queue(); Tv tv = new Tv(); DesktopGuardRecovery loop = new DesktopGuardRecovery(q, tv);
        loop.start(); q.next(); q.next(); tv.bindsOnEnsure = true; q.drain();
        assertTrue(tv.bound); assertEquals(0, tv.removes);
    }
}
