package org.serene.android;

import android.view.KeyEvent;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.EnumMap;

final class HardwareShortcuts {
    private static final int CTRL = KeyEvent.META_CTRL_ON;
    private static final int SHIFT = KeyEvent.META_SHIFT_ON;
    private static final int ALT = KeyEvent.META_ALT_ON;
    private static final int META = KeyEvent.META_META_ON;
    private static final int MODIFIERS = CTRL | SHIFT | ALT | META;

    enum Action {
        ADDRESS("Focus address bar", KeyEvent.KEYCODE_L, CTRL),
        NEW_TAB("New tab", KeyEvent.KEYCODE_T, CTRL),
        CLOSE_TAB("Close tab", KeyEvent.KEYCODE_W, CTRL),
        RELOAD("Reload tab", KeyEvent.KEYCODE_R, CTRL),
        FIND("Find in page", KeyEvent.KEYCODE_F, CTRL),
        COMMANDS("Command palette", KeyEvent.KEYCODE_K, CTRL | SHIFT),
        HOME("Show Space", KeyEvent.KEYCODE_H, CTRL | SHIFT),
        NEXT_TAB("Next tab", KeyEvent.KEYCODE_TAB, CTRL),
        PREVIOUS_TAB("Previous tab", KeyEvent.KEYCODE_TAB, CTRL | SHIFT),
        NEXT_SPACE("Next Space", KeyEvent.KEYCODE_DPAD_RIGHT, CTRL | ALT),
        PREVIOUS_SPACE("Previous Space", KeyEvent.KEYCODE_DPAD_LEFT, CTRL | ALT);

        final String label;
        final Chord defaultChord;

        Action(String label, int key, int modifiers) {
            this.label = label;
            defaultChord = new Chord(key, modifiers);
        }
    }

    record Chord(int key, int modifiers) {
        static Chord from(KeyEvent event) {
            return of(event.getKeyCode(), event.getMetaState());
        }

        static Chord of(int key, int metaState) {
            int modifiers = KeyEvent.normalizeMetaState(metaState) & MODIFIERS;
            boolean function = key >= KeyEvent.KEYCODE_F1 && key <= KeyEvent.KEYCODE_F12;
            boolean regular = key >= KeyEvent.KEYCODE_A && key <= KeyEvent.KEYCODE_Z
                    || key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9
                    || key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_RIGHT
                    || key == KeyEvent.KEYCODE_TAB || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_SPACE
                    || key == KeyEvent.KEYCODE_PAGE_UP || key == KeyEvent.KEYCODE_PAGE_DOWN;
            return function || regular && (modifiers & (CTRL | ALT | META)) != 0 ? new Chord(key, modifiers) : null;
        }

        String label() {
            var keys = new ArrayList<String>();
            if ((modifiers & CTRL) != 0) keys.add("Ctrl");
            if ((modifiers & ALT) != 0) keys.add("Alt");
            if ((modifiers & SHIFT) != 0) keys.add("Shift");
            if ((modifiers & META) != 0) keys.add("Meta");
            keys.add(switch (key) {
                case KeyEvent.KEYCODE_DPAD_LEFT -> "Left";
                case KeyEvent.KEYCODE_DPAD_RIGHT -> "Right";
                case KeyEvent.KEYCODE_DPAD_UP -> "Up";
                case KeyEvent.KEYCODE_DPAD_DOWN -> "Down";
                case KeyEvent.KEYCODE_PAGE_UP -> "Page Up";
                case KeyEvent.KEYCODE_PAGE_DOWN -> "Page Down";
                case KeyEvent.KEYCODE_ENTER -> "Enter";
                case KeyEvent.KEYCODE_SPACE -> "Space";
                case KeyEvent.KEYCODE_TAB -> "Tab";
                default -> KeyEvent.keyCodeToString(key).replace("KEYCODE_", "");
            });
            return String.join(" + ", keys);
        }
    }

    private final EnumMap<Action, Chord> overrides = new EnumMap<>(Action.class);

    Chord chord(Action action) {
        return overrides.containsKey(action) ? overrides.get(action) : action.defaultChord;
    }

    Action action(Chord chord) {
        if (chord == null) return null;
        for (Action action : Action.values()) if (chord.equals(chord(action))) return action;
        return null;
    }

    void assign(Action action, Chord chord) {
        Action previous = action(chord);
        if (previous != null && previous != action) overrides.put(previous, null);
        if (action.defaultChord.equals(chord)) overrides.remove(action);
        else overrides.put(action, chord);
    }

    void reset() {
        overrides.clear();
    }

    void read(String raw) {
        if (raw == null) return;
        try {
            JSONObject data = new JSONObject(raw);
            for (Action action : Action.values()) {
                if (!data.has(action.name())) continue;
                if (data.isNull(action.name())) overrides.put(action, null);
                else {
                    JSONObject item = data.optJSONObject(action.name());
                    if (item == null) continue;
                    Chord chord = Chord.of(item.optInt("key"), item.optInt("modifiers"));
                    if (chord != null) overrides.put(action, chord);
                }
            }
        } catch (JSONException ignored) {
            // Keep the default shortcuts if settings could not be decoded.
        }
    }

    String write() {
        try {
            JSONObject result = new JSONObject();
            for (var entry : overrides.entrySet()) {
                Chord chord = entry.getValue();
                result.put(entry.getKey().name(), chord == null ? JSONObject.NULL
                        : new JSONObject().put("key", chord.key()).put("modifiers", chord.modifiers()));
            }
            return result.toString();
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not save hardware shortcuts", failure);
        }
    }
}
