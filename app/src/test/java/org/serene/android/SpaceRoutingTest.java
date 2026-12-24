package org.serene.android;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Set;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SpaceRoutingTest {
    @Test public void routesInOrderWithDesktopUrlMatchingAndExternalFallback() {
        SpaceRouting routing = new SpaceRouting();
        routing.external = "default";
        routing.put(null, "EXAMPLE.ORG/docs/", SpaceRouting.Match.EQUALS, "exact");
        routing.put(null, "example\\.org/issue/[0-9]+$", SpaceRouting.Match.REGEX, "issues");
        routing.put(null, "example.org", SpaceRouting.Match.CONTAINS, "general");
        var spaces = Set.of("default", "exact", "issues", "general");

        assertEquals("exact", routing.destination("https://www.example.org/DOCS", true, spaces::contains));
        assertEquals("issues", routing.destination("https://example.org/ISSUE/42", false, spaces::contains));
        assertEquals("general", routing.destination("https://example.org/docs/next", false, spaces::contains));
        assertEquals("default", routing.destination("https://example.net", true, spaces::contains));
        assertEquals(SpaceRouting.CURRENT, routing.destination("https://example.net", false, spaces::contains));
        assertEquals(SpaceRouting.CURRENT, routing.destination("about:blank", true, spaces::contains));
        assertEquals(SpaceRouting.CURRENT, routing.destination("https://user@example.org", true, spaces::contains));
        assertEquals("general", routing.destination("https://example.org/docs", true, id -> id.equals("general")));
    }

    @Test public void settingsPersistAndDeletingSpaceClearsItsRulesAndFallback() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("spaceRoutingTest", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var destination = new WorkspaceStore.Space("Work", store.active.containerId, 1);
        store.spaces.add(destination);
        store.routing.external = destination.id;
        store.routing.put(null, "example.org", SpaceRouting.Match.CONTAINS, destination.id);
        store.routing.put(null, "public", SpaceRouting.Match.CONTAINS, SpaceRouting.CURRENT);
        store.save();
        store.saveRouting();

        var restored = new WorkspaceStore(prefs);
        assertEquals(destination.id, restored.routing.external);
        assertEquals(destination.id, restored.routing.rules.get(0).destination());
        assertTrue(restored.removeSpace(restored.spaces.get(1)));
        restored.save();
        var reopened = new WorkspaceStore(prefs);
        assertEquals(SpaceRouting.CURRENT, reopened.routing.external);
        assertEquals(1, reopened.routing.rules.size());
        assertEquals(SpaceRouting.CURRENT, reopened.routing.rules.get(0).destination());
    }
}
