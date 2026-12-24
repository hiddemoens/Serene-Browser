package org.serene.android;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CommandPaletteTest {
    @Test public void searchMatchesAcrossWordsAndPrefersTitlePrefix() {
        var tab = new CommandPalette.Action(0, "Example documentation", "docs.example.org", () -> {});
        var folder = new CommandPalette.Action(0, "New folder", () -> {});
        var work = new CommandPalette.Action(0, "Switch to Work", "Space", () -> {});
        var more = new CommandPalette.Action(0, "Open New tab guide", "Example", () -> {});
        var actions = List.of(more, folder, tab, work);

        assertEquals(actions, CommandPalette.matches(actions, " "));
        assertEquals(List.of(folder, more), CommandPalette.matches(actions, "new"));
        assertEquals(List.of(tab), CommandPalette.matches(actions, "EXAMPLE docs"));
        assertEquals(List.of(work), CommandPalette.matches(actions, "work space"));
        assertTrue(CommandPalette.matches(actions, "missing").isEmpty());
    }
}
