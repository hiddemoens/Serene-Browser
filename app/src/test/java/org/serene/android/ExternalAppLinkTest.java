package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ExternalAppLinkTest {
    @Test public void intentLinkKeepsDestinationAndStripsUntrustedIntentFields() {
        ExternalAppLink link = ExternalAppLink.parse("intent://authorize/return#Intent;scheme=examplebank;"
                + "package=org.example.bank;component=org.example.bank/.Internal;"
                + "action=android.intent.action.SEND;launchFlags=0x10000001;S.token=untrusted;"
                + "S.browser_fallback_url=https%3A%2F%2Fexample.test%2Fcontinue;end");

        assertEquals("examplebank://authorize/return", link.intent().getDataString());
        assertEquals("org.example.bank", link.intent().getPackage());
        assertEquals(Intent.ACTION_VIEW, link.intent().getAction());
        assertTrue(link.intent().hasCategory(Intent.CATEGORY_BROWSABLE));
        assertEquals(0, link.intent().getFlags());
        assertNull(link.intent().getComponent());
        assertNull(link.intent().getExtras());
        assertEquals("https://example.test/continue", link.fallback().toString());
    }

    @Test public void webLinkRequiresADefaultNonBrowserHandler() {
        ExternalAppLink link = ExternalAppLink.parse("https://example.test/authorize");
        assertTrue(link.webLink());
        assertEquals(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER | Intent.FLAG_ACTIVITY_REQUIRE_DEFAULT,
                link.intent().getFlags());
    }

    @Test public void githubWebLinksStayInGecko() {
        assertNull(ExternalAppLink.parse("https://github.com/example/project/pull/42"));
        assertNull(ExternalAppLink.parse("https://www.GitHub.com/example/project"));
        assertTrue(ExternalAppLink.parse("https://github.com.example.test/project").webLink());
    }

    @Test public void internalTargetsAndNonWebFallbacksAreRejected() {
        assertNull(ExternalAppLink.parse("intent://secret#Intent;scheme=content;end"));
        assertNull(ExternalAppLink.parse("intent://callback#Intent;scheme=examplebank"));
        assertNull(ExternalAppLink.parse("javascript:alert(1)"));
        assertNull(ExternalAppLink.parse("intent://callback#Intent;scheme=examplebank;"
                + "S.browser_fallback_url=file%3A%2F%2F%2Fsecret;end").fallback());
    }
}
