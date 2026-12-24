package org.serene.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

final class SpaceRouting {
    static final String CURRENT = "most-recent-space";

    enum Match {
        CONTAINS("contains", "Contains"), EQUALS("equal-to", "Equals"), REGEX("regex", "Regex");

        final String key, label;

        Match(String key, String label) {
            this.key = key;
            this.label = label;
        }

        static Match fromKey(String key) {
            for (Match match : values()) if (match.key.equals(key)) return match;
            return null;
        }
    }

    record Rule(String id, String reference, Match match, String destination, Pattern pattern) {
        Rule(String id, String reference, Match match, String destination) {
            this(id, reference.trim(), match, destination, match == Match.REGEX
                    ? Pattern.compile(reference.trim(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE) : null);
        }

        boolean matches(String url, String lower) {
            return switch (match) {
                case CONTAINS -> lower.contains(reference.toLowerCase(Locale.ROOT));
                case EQUALS -> normalize(lower).equals(normalize(reference.toLowerCase(Locale.ROOT)));
                case REGEX -> pattern.matcher(url).find();
            };
        }
    }

    final ArrayList<Rule> rules = new ArrayList<>();
    String external = CURRENT;

    String destination(String url, boolean fromExternal, Predicate<String> exists) {
        if (!webUrl(url)) return CURRENT;
        String lower = url.toLowerCase(Locale.ROOT);
        for (Rule rule : rules) {
            if ((CURRENT.equals(rule.destination()) || exists.test(rule.destination())) && rule.matches(url, lower))
                return rule.destination();
        }
        return fromExternal && exists.test(external) ? external : CURRENT;
    }

    void put(Rule before, String reference, Match match, String destination) {
        Rule rule = new Rule(before == null ? UUID.randomUUID().toString() : before.id(), reference, match, destination);
        int index = rules.indexOf(before);
        if (index < 0) rules.add(rule);
        else rules.set(index, rule);
    }

    void removeSpace(String id) {
        rules.removeIf(rule -> rule.destination().equals(id));
        if (external.equals(id)) external = CURRENT;
    }

    void read(String raw) {
        if (raw == null) return;
        try {
            JSONObject data = new JSONObject(raw);
            external = data.optString("defaultRouteExternal", CURRENT);
            JSONArray entries = data.optJSONArray("routes");
            for (int i = 0; entries != null && i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                String id = entry.optString("id"), reference = entry.optString("reference");
                Match match = Match.fromKey(entry.optString("matchType"));
                if (id.isEmpty() || reference.isBlank() || match == null) continue;
                try {
                    rules.add(new Rule(id, reference, match, entry.optString("openIn", CURRENT)));
                } catch (PatternSyntaxException ignored) {
                    // Ignore individual invalid patterns in saved rules.
                }
            }
        } catch (JSONException ignored) {
            // A damaged rules file leaves routing disabled.
        }
    }

    String write() {
        try {
            JSONArray entries = new JSONArray();
            for (Rule rule : rules) entries.put(new JSONObject().put("id", rule.id())
                    .put("reference", rule.reference()).put("matchType", rule.match().key)
                    .put("openIn", rule.destination()));
            return new JSONObject().put("routes", entries).put("defaultRouteExternal", external).toString();
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not save Space Routing", failure);
        }
    }

    private static boolean webUrl(String url) {
        if (url == null) return false;
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && uri.getRawAuthority() != null && !uri.getRawAuthority().isEmpty() && uri.getRawUserInfo() == null;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static String normalize(String value) {
        String clean = value.trim().replaceFirst("^https?://", "");
        if (clean.startsWith("www.")) clean = clean.substring(4);
        return clean.endsWith("/") ? clean.substring(0, clean.length() - 1) : clean;
    }
}
