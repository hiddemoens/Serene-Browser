package org.serene.android;

import static org.junit.Assert.*;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = android.app.Application.class)
public class PinIntegrationsTest {
    @Test public void usesOnlyCanonicalGitHubPullRequestPaths() {
        var pull = PinIntegrations.match("https://github.com/example/project/pull/42/files?view=1#diff").pull();
        assertNotNull(pull);
        assertEquals("https://github.com/example/project/pull/42/checks", pull.checksUrl());
        assertNull(PinIntegrations.match("https://github.com.example.org/example/project/pull/42"));
        assertNull(PinIntegrations.match("https://user@github.com/example/project/pull/42"));
        assertNull(PinIntegrations.match("https://github.com/example/project/issues/42"));
        assertNull(PinIntegrations.match("https://github.com/../project/pull/42"));
    }

    @Test public void distinguishesChecksFromUnknownResultsAndRejectsMismatchedPr() throws Exception {
        var pull = PinIntegrations.match("https://github.com/example/project/pull/42").pull();
        String passing = "<span data-favicon-override='https://github.githubassets.com/favicons/favicon-success.svg'></span>";
        assertEquals(new PinIntegrations.Preview("Example PR", "Open", "Checks passed"),
                PinIntegrations.parse(pull, page(42, passing)));
        assertEquals("Check status unavailable", PinIntegrations.parse(pull, page(42, "")).checks());
        assertThrows(JSONException.class, () -> PinIntegrations.parse(pull, page(41, passing)));
    }

    @Test public void keepsGoogleAccountSlotsAndDoesNotGuessForConflictingAccounts() {
        var gmail = PinIntegrations.match("https://mail.google.com/mail/u/2/#inbox");
        assertEquals("https://mail.google.com/mail/u/2/feed/atom/%5Esq_ig_i_personal", gmail.resource());
        var calendar = PinIntegrations.match("https://calendar.google.com/calendar/?authuser=%32");
        assertEquals("https://calendar.google.com/calendar/u/2/r/agenda", calendar.page());
        assertNull(PinIntegrations.match("https://mail.google.com/mail/u/2/?authuser=1"));
        assertNull(PinIntegrations.match("https://calendar.google.com.evil.example/calendar/u/2"));
    }

    @Test public void gmailUsesThePinnedAccountForUnreadItemsAndCompose() throws Exception {
        var target = PinIntegrations.match("https://mail.google.com/mail/u/2/#inbox");
        var panel = PinIntegrations.panel(target, """
                <feed xmlns="http://purl.org/atom/ns#"><fullcount>2</fullcount>
                  <entry><title>Review &amp; approval</title><author><name>Example</name></author>
                    <link href="https://mail.google.com/mail?account_id=someone&amp;message_id=abcd"/>
                  </entry>
                </feed>
                """);
        assertEquals("2 unread messages", panel.summary());
        assertEquals(new PinIntegrations.Link("Review & approval", "Example",
                "https://mail.google.com/mail/u/2/#inbox/abcd"), panel.items().get(0));
        assertEquals("https://mail.google.com/mail/u/2/#inbox?compose=new", panel.action().url());
        assertThrows(JSONException.class, () -> PinIntegrations.panel(target, "<html>Sign in</html>"));
    }

    @Test public void calendarLinkTargetsTheSameAccountAndDistinguishesEmptyFromUnreadable() throws Exception {
        var target = PinIntegrations.match("https://calendar.google.com/calendar/u/3/r/week");
        var event = PinIntegrations.panel(target, """
                [{"id":"YWJjZA","title":"Review","detail":"9:00 AM"}]
                """).items().get(0);
        assertEquals("https://calendar.google.com/calendar/u/3/r/eventedit/YWJjZA", event.url());
        assertEquals("No upcoming events", PinIntegrations.panel(target, "[]").summary());
        assertThrows(JSONException.class, () -> PinIntegrations.panel(target, """
                [{"id":"//example.org","title":"Not a Calendar event"}]
                """));
    }

    @Test public void recentItemsAreSortedAndKeepLinksOnTheirService() throws Exception {
        var notion = PinIntegrations.match("https://www.notion.so/2d04c78e5d5944da9db321618cc633ec");
        var pages = PinIntegrations.panel(notion, """
                {"pages":[{"id":"d5d758bb-e325-4eb6-84d2-51f0357b9f5e","name":"Earlier","visitedAt":2},
                  {"id":"ab542b57-0160-4669-9b01-f702a57bd773","name":"Latest","visitedAt":4}]}
                """).items();
        assertEquals("Latest", pages.get(0).title());
        assertEquals("https://app.notion.com/p/ab542b57016046699b01f702a57bd773", pages.get(0).url());

        var figma = PinIntegrations.match("https://figma.com/design/AbC123");
        var files = PinIntegrations.panel(figma, """
                {"meta":{"recent_files":[{"key":"old","name":"Earlier","updated_at":"2025-01-01T10:00:00Z"},
                  {"key":"new","name":"Latest","touched_at":"2025-02-01T10:00:00Z"}]}}
                """).items();
        assertEquals("https://www.figma.com/file/new", files.get(0).url());
        assertThrows(JSONException.class, () -> PinIntegrations.panel(figma, "{}"));
    }

    private static String page(int number, String markup) throws JSONException {
        JSONObject data = new JSONObject().put("payload", new JSONObject()
                .put("pullRequestsLayoutRoute", new JSONObject().put("pullRequest", new JSONObject()
                        .put("number", number).put("title", "Example PR").put("state", "OPEN")))
                .put("pullRequestsChecksRoute.Main", new JSONObject().put("value", markup)));
        return "<script type='application/json' data-target='react-app.embeddedData'>" + data + "</script>";
    }
}
