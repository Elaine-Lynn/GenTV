package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class HomeContentReturnFocusTest {
    @Test public void returnsToTheSelectedItemOnlyAfterLeaving() {
        HomeContentReturnFocus focus=new HomeContentReturnFocus();
        focus.prepare("source", "identity", "third", "activity", "action");
        assertNull(focus.candidate("source", "identity", true, 100));
        focus.leftWindow();
        assertEquals("third",focus.candidate("source", "identity", true, 100).id);
        focus.clear();
        assertNull(focus.candidate("source", "identity", true, 101));
    }

    @Test public void movingToAnotherSourceCancelsTheReturn() {
        HomeContentReturnFocus focus=new HomeContentReturnFocus();
        focus.prepare("source", "identity", "third", "activity", "action");
        focus.leftWindow();
        focus.sourceChanged("another");
        assertNull(focus.candidate("source", "identity", true, 100));
    }

    @Test public void doesNotStealFocusOrRestoreChangedIdentity() {
        HomeContentReturnFocus focus=new HomeContentReturnFocus();
        focus.prepare("source", "identity", "third", "activity", "action");focus.leftWindow();
        assertNull(focus.candidate("source", "identity", false, 100));
        focus.prepare("source", "identity", "third", "activity", "action");focus.leftWindow();
        assertNull(focus.candidate("source", "different", true, 100));
    }

    @Test public void failedLaunchClearsTheSelection() {
        HomeContentReturnFocus focus=new HomeContentReturnFocus();
        focus.prepare("source", "identity", "third", "activity", "action");focus.clear();focus.leftWindow();
        assertNull(focus.candidate("source", "identity", true, 100));
    }

    @Test public void waitsForTheItemThenExpires() {
        HomeContentReturnFocus focus=new HomeContentReturnFocus();
        focus.prepare("source", "identity", "third", "activity", "action");focus.leftWindow();
        assertEquals("action",focus.candidate("source", "identity", true, 100).action);
        assertEquals("third",focus.candidate("source", "identity", true, 30_099).id);
        assertNull(focus.candidate("source", "identity", true, 30_100));
    }
}
