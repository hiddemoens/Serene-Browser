package org.serene.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class CommandPalette {
    record Action(int icon, String title, String detail, Runnable run) {
        Action(int icon, String title, Runnable run) {
            this(icon, title, "", run);
        }
    }

    static List<Action> matches(List<Action> actions, String query) {
        String term = query.trim().toLowerCase(Locale.ROOT);
        if (term.isEmpty()) return actions;
        String[] words = term.split("\\s+");
        List<Action> starts = new ArrayList<>();
        List<Action> remaining = new ArrayList<>();
        for (Action action : actions) {
            String title = action.title().toLowerCase(Locale.ROOT);
            String searchable = title + " " + action.detail().toLowerCase(Locale.ROOT);
            boolean matched = true;
            for (String word : words) {
                if (!searchable.contains(word)) {
                    matched = false;
                    break;
                }
            }
            if (matched) (title.startsWith(term) ? starts : remaining).add(action);
        }
        starts.addAll(remaining);
        return starts;
    }

    private CommandPalette() {}
}
