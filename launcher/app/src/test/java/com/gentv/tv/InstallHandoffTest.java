package com.gentv.tv;

import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public class InstallHandoffTest {
    @Test public void downloadFinishingAfterPauseWaitsForResumeAndInstallsOnlyOnce() {
        InstallHandoff handoff = new InstallHandoff();
        int[] installs = {0};
        handoff.resume();
        handoff.pause(); // There is no session yet to pause: the download is still running.
        handoff.whenResumed(() -> installs[0]++);
        assertEquals(0, installs[0]);
        handoff.resume();
        handoff.resume();
        assertEquals(1, installs[0]);
    }

    @Test public void foregroundCompletionHandsOffImmediately() {
        InstallHandoff handoff = new InstallHandoff();
        handoff.resume();
        int[] installs = {0};
        handoff.whenResumed(() -> installs[0]++);
        assertEquals(1, installs[0]);
    }

    @Test public void cancellingPendingDownloadPreventsInstallationOnReturn() {
        InstallHandoff handoff = new InstallHandoff();
        handoff.whenResumed(() -> fail("cancelled download opened an installer"));
        handoff.cancel();
        handoff.resume();
    }

    @Test public void fallbackUriPreparedAfterPauseWaitsForReturn() {
        InstallHandoff handoff = new InstallHandoff();
        handoff.resume();
        Consumer<Runnable> prepared = handoff.dispatcher();
        handoff.pause();
        int[] screens = {0};
        prepared.accept(() -> screens[0]++);
        assertEquals(0, screens[0]);
        handoff.resume();
        assertEquals(1, screens[0]);
    }

    @Test public void lateUriForCancelledInstallCannotReplaceNewInstall() {
        InstallHandoff handoff = new InstallHandoff();
        Consumer<Runnable> old = handoff.dispatcher();
        handoff.cancel();
        int[] installs = {0};
        handoff.whenResumed(() -> installs[0]++);
        old.accept(() -> fail("old installer revived"));
        handoff.resume();
        assertEquals(1, installs[0]);
    }

    @Test public void destroyedPageDiscardsQueuedAndFutureCallbacks() {
        InstallHandoff handoff = new InstallHandoff();
        Consumer<Runnable> old = handoff.dispatcher();
        handoff.whenResumed(() -> fail("destroyed page opened an installer"));
        handoff.close();
        old.accept(() -> fail("late URI revived a destroyed page"));
        handoff.whenResumed(() -> fail("late download revived a destroyed page"));
        handoff.resume();
    }

    @Test public void staleAndReplacedPreparationsAreDiscardedExactlyOnce() {
        InstallHandoff handoff = new InstallHandoff();
        int[] cleaned = {0};
        InstallHandoff.Dispatcher old = handoff.dispatcher();
        old.dispatch(() -> fail("cancelled"), () -> cleaned[0]++);
        handoff.cancel();
        handoff.dispatcher().dispatch(() -> fail("replaced"), () -> cleaned[0]++);
        old.dispatch(() -> fail("late"), () -> cleaned[0]++);
        handoff.dispatcher().dispatch(() -> { }, () -> fail("already opened"));
        handoff.resume();
        handoff.close();
        assertEquals(3, cleaned[0]);
    }
}
