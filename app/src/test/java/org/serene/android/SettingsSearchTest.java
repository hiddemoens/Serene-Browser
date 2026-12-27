package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class SettingsSearchTest {
    private static SettingsSearch.Result setting(String title, String section, String description) {
        return new SettingsSearch.Result(0, title, section, description, () -> {});
    }

    @Test public void prioritizesExactNamesOverTitleAndDescriptionMatches() {
        var websiteTheme = setting("Website theme", "Look and feel", "Dark Light System");
        var browserTheme = setting("Browser theme", "Look and feel", "Dark Light System");
        var appearance = setting("Look and feel", "Browser", "Browser theme and layout");
        var entries = List.of(appearance, websiteTheme, browserTheme);

        assertEquals(List.of(browserTheme, appearance), SettingsSearch.find(entries, " BROWSER theme "));
        assertEquals(List.of(websiteTheme, browserTheme, appearance), SettingsSearch.find(entries, "theme"));
    }

    @Test public void matchesPunctuationDescriptionsAndQualifiedSettings() {
        var https = setting("HTTPS-Only Mode", "Privacy and security", "Require encrypted connections");
        var zoom = setting("Always allow zoom", "Browsing and search", "Allow pinch zoom");
        var entries = List.of(https, zoom);

        assertEquals(List.of(https), SettingsSearch.find(entries, "https only"));
        assertEquals(List.of(https), SettingsSearch.find(entries, "privacy encrypted"));
        assertEquals(List.of(zoom), SettingsSearch.find(entries, "pinch"));
        assertTrue(SettingsSearch.find(entries, "search").isEmpty());
        assertTrue(SettingsSearch.find(entries, "unknown setting").isEmpty());
        assertTrue(SettingsSearch.find(entries, "   ").isEmpty());
    }
}
