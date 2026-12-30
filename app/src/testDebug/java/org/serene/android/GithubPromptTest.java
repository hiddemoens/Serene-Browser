package org.serene.android;

import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class GithubPromptTest {
    @Test public void onlyUserDismissalSuppressesAutomaticOffersForSameVersion() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        var host = new FrameLayout(activity);
        var updates = new AppUpdates(activity, new SereneChrome(activity), host);
        try {
            ReflectionHelpers.callInstanceMethod(updates, "ready", from(String.class, "1.0"));
            TestViews.action(host, "Dismiss or cancel update").performClick();
            assertFalse(AppUpdates.shouldOffer("1.0", false));
            assertTrue(AppUpdates.shouldOffer("1.0", true));
            assertTrue(AppUpdates.shouldOffer("1.1", false));
            ReflectionHelpers.callInstanceMethod(updates, "ready", from(String.class, "1.1"));
            updates.close();
            assertTrue(AppUpdates.shouldOffer("1.1", false));
        } finally {
            ReflectionHelpers.setStaticField(AppUpdates.class, "dismissedVersion", null);
        }
    }
}
