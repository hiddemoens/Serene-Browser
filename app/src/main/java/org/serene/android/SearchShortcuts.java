package org.serene.android;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Locale;

final class SearchShortcuts {
    private static final String PLACEHOLDER = "%s";
    private static final String TEST_TERM = "serene-search-query-placeholder";
    final ArrayList<Shortcut> entries = new ArrayList<>();

    record Shortcut(String keyword, String template) {
        String host() {
            return Uri.parse(template.replace(PLACEHOLDER, TEST_TERM)).getHost();
        }
    }

    static String keyword(String text) {
        String key = text.trim().toLowerCase(Locale.ROOT);
        if (key.startsWith("@")) key = key.substring(1);
        return key;
    }

    static boolean validKeyword(String text) {
        return keyword(text).matches("[a-z0-9][a-z0-9_-]{0,31}");
    }

    static boolean validTemplate(String text) {
        String template = text.trim();
        if (!template.contains(PLACEHOLDER)) return false;
        try {
            URI uri = URI.create(template.replace(PLACEHOLDER, TEST_TERM));
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && !uri.getRawAuthority().contains(TEST_TERM);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    boolean available(String keyword, Shortcut existing) {
        return validKeyword(keyword) && entries.stream().noneMatch(entry -> entry != existing
                && entry.keyword().equals(keyword(keyword)));
    }

    void put(Shortcut existing, String keyword, String template) {
        if (!available(keyword, existing) || !validTemplate(template))
            throw new IllegalArgumentException("Invalid search shortcut");
        Shortcut updated = new Shortcut(keyword(keyword), template.trim());
        int index = entries.indexOf(existing);
        if (index < 0) entries.add(updated);
        else entries.set(index, updated);
    }

    String resolve(String input) {
        String value = input.trim();
        int end = 0;
        while (end < value.length() && !Character.isWhitespace(value.charAt(end))) end++;
        if (end == value.length()) return null;
        String key = keyword(value.substring(0, end));
        int start = end;
        while (start < value.length() && Character.isWhitespace(value.charAt(start))) start++;
        if (start == value.length()) return null;
        String term = value.substring(start);
        for (Shortcut shortcut : entries) {
            if (shortcut.keyword().equals(key)) return shortcut.template().replace(PLACEHOLDER, Uri.encode(term));
        }
        return null;
    }

    void read(String raw) {
        if (raw == null) return;
        try {
            JSONArray data = new JSONArray(raw);
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String keyword = item.optString("keyword"), template = item.optString("template");
                if (available(keyword, null) && validTemplate(template)) put(null, keyword, template);
            }
        } catch (JSONException ignored) {
            // Leave unreadable preferences out of address resolution.
        }
    }

    String write() {
        try {
            JSONArray data = new JSONArray();
            for (Shortcut entry : entries) data.put(new JSONObject().put("keyword", entry.keyword())
                    .put("template", entry.template()));
            return data.toString();
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not save search shortcuts", failure);
        }
    }
}
