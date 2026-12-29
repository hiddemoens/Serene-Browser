package org.serene.android;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class SettingsSearch {
    private static final Pattern WORD_SEPARATOR = Pattern.compile("[^\\p{L}\\p{N}]+");

    record Result(int icon, String title, String section, Runnable open, String normalizedTitle,
                  String detail, String path) {
        Result(int icon, String title, String section, String description, Runnable open) {
            this(icon, title, section, open, normalize(title), normalize(description));
        }

        private Result(int icon, String title, String section, Runnable open, String name, String description) {
            this(icon, title, section, open, name, name + " " + description,
                    name + " " + description + " " + normalize(section));
        }
    }

    static List<Result> find(List<Result> entries, String query) {
        String normalized = normalize(query);
        if (normalized.isEmpty()) return List.of();
        String[] terms = normalized.split(" ");
        record Match(Result result, int rank) {}
        List<Match> matches = new ArrayList<>();
        for (Result entry : entries) {
            String title = entry.normalizedTitle();
            String detail = entry.detail();
            if (!containsAll(entry.path(), terms)) continue;
            if (title.equals(normalized)) matches.add(new Match(entry, 0));
            else if (containsAll(title, terms)) matches.add(new Match(entry, 1));
            else if (containsAll(detail, terms)) matches.add(new Match(entry, 2));
            else {
                for (String term : terms) {
                    if (detail.contains(term)) {
                        matches.add(new Match(entry, 3));
                        break;
                    }
                }
            }
        }
        matches.sort(Comparator.comparingInt(Match::rank));
        return matches.stream().map(Match::result).collect(java.util.stream.Collectors.toList());
    }

    private static boolean containsAll(String text, String[] terms) {
        for (String term : terms) {
            if (!text.contains(term)) return false;
        }
        return true;
    }

    private static String normalize(String text) {
        return text == null ? "" : WORD_SEPARATOR.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }
}
