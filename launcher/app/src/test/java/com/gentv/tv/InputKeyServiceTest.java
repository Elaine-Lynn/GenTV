package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class InputKeyServiceTest {
    @Test public void missingHandlerLeavesThePhysicalSourceKeyToFirmware() {
        assertTrue(InputKeyService.isInputKey(KeyEvent.KEYCODE_TV_INPUT, new int[0]));
        assertTrue(InputKeyService.isInputKey(KeyEvent.KEYCODE_TV, new int[0]));
        Runnable unexpected = () -> { throw new AssertionError("Unavailable activity was launched"); };
        assertFalse(InputKeyService.handleInputKey(KeyEvent.ACTION_DOWN, false, () -> false, unexpected));
        assertFalse(InputKeyService.handleInputKey(KeyEvent.ACTION_UP, false, () -> false, unexpected));
    }

    @Test public void validHandlerConsumesThePressAndOpensOnUncancelledKeyUp() {
        AtomicInteger starts = new AtomicInteger();
        assertTrue(InputKeyService.handleInputKey(KeyEvent.ACTION_DOWN, false, () -> true, starts::incrementAndGet));
        assertTrue(InputKeyService.handleInputKey(KeyEvent.ACTION_UP, true, () -> true, starts::incrementAndGet));
        assertEquals(0, starts.get());
        assertTrue(InputKeyService.handleInputKey(KeyEvent.ACTION_UP, false, () -> true, starts::incrementAndGet));
        assertEquals(1, starts.get());
    }

    @Test public void launchRejectedAfterResolutionLeavesTheKeyUnhandled() {
        assertFalse(InputKeyService.handleInputKey(KeyEvent.ACTION_UP, false, () -> true, () -> {
            throw new SecurityException("Permission changed after resolution");
        }));
    }
}
