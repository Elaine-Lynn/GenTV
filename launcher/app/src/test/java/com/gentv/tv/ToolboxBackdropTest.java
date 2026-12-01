package com.gentv.tv;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public class ToolboxBackdropTest {
    @Before public void resetVisibility() {
        Object reset = new Object();
        ToolboxBackdrop.visible(reset, true);
        ToolboxBackdrop.visible(reset, false);
    }

    @Test public void replacedPanelCannotClearTheNewPanelsBackdrop() {
        Object first = new Object(), replacement = new Object();
        ToolboxBackdrop.visible(first, true);
        ToolboxBackdrop.visible(replacement, true);
        ToolboxBackdrop.visible(first, false);
        assertTrue(ToolboxBackdrop.visible());
        ToolboxBackdrop.visible(replacement, false);
        assertFalse(ToolboxBackdrop.visible());
    }

    @Test public void reopeningSamePanelCanKeepItsBackdropUntilItCloses() {
        Object panel = new Object();
        ToolboxBackdrop.visible(panel, true);
        ToolboxBackdrop.visible(panel, true);
        assertTrue(ToolboxBackdrop.visible());
        ToolboxBackdrop.visible(panel, false);
        assertFalse(ToolboxBackdrop.visible());
    }

    @Test public void oldHomeCannotUnsubscribeItsReplacement() {
        AtomicInteger first = new AtomicInteger(), replacement = new AtomicInteger();
        Runnable oldListener = first::incrementAndGet, newListener = replacement::incrementAndGet;
        ToolboxBackdrop.observe(oldListener);
        ToolboxBackdrop.observe(newListener);
        ToolboxBackdrop.stopObserving(oldListener);
        Object panel = new Object();
        ToolboxBackdrop.visible(panel, true);
        assertEquals(1, first.get());
        assertEquals(2, replacement.get());
        ToolboxBackdrop.stopObserving(newListener);
        ToolboxBackdrop.visible(panel, false);
    }
}
