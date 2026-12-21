package com.gentv.tv;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class DialogSlotTest {
    @Test public void replacementDismissesPreviousAndIgnoresItsLateListener() {
        List<String> dismissed = new ArrayList<>();
        DialogSlot<String> slot = new DialogSlot<>(dismissed::add);
        assertTrue(slot.replace("first"));
        assertTrue(slot.replace("second"));
        assertFalse(slot.clear("first"));
        slot.close();
        assertEquals(Arrays.asList("first", "second"), dismissed);
    }

    @Test public void destroyClosesDetailsAndNestedOverlayAndRejectsLateShows() {
        List<String> dismissed = new ArrayList<>();
        DialogSlot<String> details = new DialogSlot<>(dismissed::add);
        DialogSlot<String> overlay = new DialogSlot<>(dismissed::add);
        details.replace("details");
        overlay.replace("permission");
        overlay.close();
        details.close();
        assertFalse(details.replace("late details"));
        assertFalse(overlay.replace("late prompt"));
        overlay.close();
        details.close();
        assertEquals(Arrays.asList("permission", "details"), dismissed);
    }

    @Test public void normalDismissalFreesSlotAndDoesNotDismissItAgainOnDestroy() {
        List<String> dismissed = new ArrayList<>();
        DialogSlot<String> slot = new DialogSlot<>(dismissed::add);
        slot.replace("about");
        dismissed.add("about");
        assertTrue(slot.clear("about"));
        slot.close();
        assertEquals(Collections.singletonList("about"), dismissed);
    }
}
