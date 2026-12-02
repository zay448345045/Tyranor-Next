package com.core.siglus;

import java.util.BitSet;
import java.util.function.IntConsumer;

/** Tracks key downs delivered by a single engine owner. VK 0 carries text only. */
final class SiglusPressedKeys {
    private final BitSet pressed = new BitSet();

    boolean shouldPress(int keyCode, boolean repeat) {
        return keyCode == 0 || !repeat || pressed.get(keyCode);
    }

    void pressed(int keyCode) {
        if (keyCode != 0) pressed.set(keyCode);
    }

    boolean release(int keyCode) {
        if (!pressed.get(keyCode)) return false;
        pressed.clear(keyCode);
        return true;
    }

    void releaseAll(IntConsumer keyUp) {
        for (int keyCode = pressed.nextSetBit(0); keyCode >= 0; keyCode = pressed.nextSetBit(keyCode + 1)) {
            pressed.clear(keyCode);
            keyUp.accept(keyCode);
        }
    }
}
