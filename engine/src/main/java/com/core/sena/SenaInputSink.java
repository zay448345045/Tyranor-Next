package com.core.sena;

import android.view.KeyEvent;
import com.core.input.CanonicalKeys;
import com.core.input.InputSink;
import java.util.HashSet;
import java.util.Set;

/** Canonical keys/buttons to winit key names; wheel and text input have no upstream ABI. */
final class SenaInputSink implements InputSink {
    private final SenaActivity host;
    private final Set<Integer> heldKeys = new HashSet<>();
    private final Set<Integer> heldButtons = new HashSet<>();

    SenaInputSink(SenaActivity host) {
        this.host = host;
    }

    @Override
    public void send(int key, boolean down) {
        if (key == CanonicalKeys.MOUSE_LEFT || key == CanonicalKeys.MOUSE_RIGHT
                || key == CanonicalKeys.MOUSE_MIDDLE) {
            int button = key == CanonicalKeys.MOUSE_LEFT ? 0
                    : key == CanonicalKeys.MOUSE_RIGHT ? 1 : 2;
            boolean changed = down ? heldButtons.add(button) : heldButtons.remove(button);
            if (changed) host.sendMouseButton(button, down);
            return;
        }
        if (key == CanonicalKeys.SCROLL_UP || key == CanonicalKeys.SCROLL_DOWN) {
            return;
        }
        String name = winitKeyName(key);
        if (name == null) return;
        if (down) {
            boolean alreadyHeld = isKeyNameHeld(name);
            if (heldKeys.add(key) && !alreadyHeld) host.sendKey(name, true);
        } else if (heldKeys.remove(key) && !isKeyNameHeld(name)) {
            host.sendKey(name, false);
        }
    }

    private boolean isKeyNameHeld(String name) {
        for (int key : heldKeys) {
            if (name.equals(winitKeyName(key))) return true;
        }
        return false;
    }

    @Override
    public void releaseAll() {
        Set<String> names = new HashSet<>();
        for (int key : heldKeys) names.add(winitKeyName(key));
        for (String name : names) host.sendKey(name, false);
        heldKeys.clear();
        for (Integer button : heldButtons) host.sendMouseButton(button, false);
        heldButtons.clear();
    }

    @Override
    public boolean performAction(int action) {
        return false;
    }

    private static String winitKeyName(int key) {
        if (key >= KeyEvent.KEYCODE_A && key <= KeyEvent.KEYCODE_Z) {
            return "Key" + (char) ('A' + key - KeyEvent.KEYCODE_A);
        }
        if (key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9) {
            return "Digit" + (char) ('0' + key - KeyEvent.KEYCODE_0);
        }
        if (key >= KeyEvent.KEYCODE_F1 && key <= KeyEvent.KEYCODE_F12) {
            return "F" + (1 + key - KeyEvent.KEYCODE_F1);
        }
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT: return "ArrowLeft";
            case KeyEvent.KEYCODE_DPAD_RIGHT: return "ArrowRight";
            case KeyEvent.KEYCODE_DPAD_UP: return "ArrowUp";
            case KeyEvent.KEYCODE_DPAD_DOWN: return "ArrowDown";
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return "Enter";
            case KeyEvent.KEYCODE_ESCAPE: return "Escape";
            case KeyEvent.KEYCODE_SPACE: return "Space";
            case KeyEvent.KEYCODE_TAB: return "Tab";
            case KeyEvent.KEYCODE_DEL: return "Backspace";
            case KeyEvent.KEYCODE_FORWARD_DEL: return "Delete";
            case KeyEvent.KEYCODE_CTRL_LEFT:
            case KeyEvent.KEYCODE_CTRL_RIGHT: return "ControlLeft";
            case KeyEvent.KEYCODE_SHIFT_LEFT:
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return "ShiftLeft";
            case KeyEvent.KEYCODE_ALT_LEFT:
            case KeyEvent.KEYCODE_ALT_RIGHT: return "AltLeft";
            case KeyEvent.KEYCODE_PAGE_UP: return "PageUp";
            case KeyEvent.KEYCODE_PAGE_DOWN: return "PageDown";
            case KeyEvent.KEYCODE_MOVE_HOME: return "Home";
            case KeyEvent.KEYCODE_MOVE_END: return "End";
            default: return null;
        }
    }
}
