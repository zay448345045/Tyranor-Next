package com.core.siglus;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public final class SiglusPressedKeysTest {
    @Test
    public void releaseRequiresADeliveredDown() {
        SiglusPressedKeys keys = new SiglusPressedKeys();
        assertFalse(keys.shouldPress(0x1B, true));
        assertFalse(keys.release(0x1B));
        assertTrue(keys.shouldPress(0x1B, false));
        keys.pressed(0x1B);
        assertTrue(keys.shouldPress(0x1B, true));
        assertTrue(keys.release(0x1B));
        assertFalse(keys.release(0x1B));
    }

    @Test
    public void resetReleasesHeldKeysAndIgnoresOrphanedRepeats() {
        SiglusPressedKeys keys = new SiglusPressedKeys();
        keys.pressed(0x10);
        keys.pressed(0x11);
        keys.pressed(0x0D);
        keys.release(0x0D);
        keys.pressed(0);

        List<Integer> released = new ArrayList<>();
        keys.releaseAll(released::add);
        keys.releaseAll(released::add);

        assertEquals(List.of(0x10, 0x11), released);
        assertFalse(keys.shouldPress(0x10, true));
        assertFalse(keys.release(0x11));
        assertTrue(keys.shouldPress(0x10, false));
    }
}
