package org.zenandroid;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import androidx.activity.ComponentActivity;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class WebsitePermissionsTest {
    @Test public void backKeepsPermissionAtAskAndBlockDeniesIt() throws Exception {
        try (var controller = Robolectric.buildActivity(ComponentActivity.class).create()) {
            var activity = controller.get();
            var session = new GeckoSession();
            String url = "https://example.test/location";
            AtomicReference<ZenDialog> dialog = new AtomicReference<>();
            WebsitePermissions permissions = new WebsitePermissions(activity, () -> session, () -> url, title -> {
                ZenDialog prompt = new ZenDialog(activity, new ZenChrome(activity), ZenChrome.TEXT,
                        new SpaceBackdrop(0, new int[0], false, false, null), false, R.drawable.ic_lock, title);
                dialog.set(prompt);
                return prompt;
            });
            controller.start().resume().visible();
            var permission = ContentPermission.fromJson(new JSONObject()
                    .put("uri", url).put("perm", "geolocation").put("value", ContentPermission.VALUE_PROMPT));

            AtomicReference<Integer> value = new AtomicReference<>();
            permissions.onContentPermissionRequest(session, permission).accept(value::set);
            dialog.get().onBackPressed();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Integer.valueOf(ContentPermission.VALUE_PROMPT), value.get());

            permissions.onContentPermissionRequest(session, permission).accept(value::set);
            var prompt = dialog.get();
            var actions = (android.widget.LinearLayout) prompt.body.getChildAt(prompt.body.getChildCount() - 1);
            actions.getChildAt(0).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Integer.valueOf(ContentPermission.VALUE_DENY), value.get());
        }
    }

    @Test public void installedWebAppHidesChromeOnlyInsideItsOwnScope() throws Exception {
        var manifest = new JSONObject().put("name", "Example").put("display", "standalone")
                .put("start_url", "https://example.test/app/index.html").put("scope", "https://example.test/app/");
        var app = WebsiteApp.fromManifest(manifest, "https://example.test/app/install.html");
        org.junit.Assert.assertNotNull(app);
        org.junit.Assert.assertTrue(app.contains("https://example.test/app/inside"));
        org.junit.Assert.assertFalse(app.contains("https://example.test/other"));
        org.junit.Assert.assertFalse(app.contains("https://example.test:444/app/other"));
        org.junit.Assert.assertFalse(app.contains("https://another.test/app/inside"));
        org.junit.Assert.assertNull(WebsiteApp.fromManifest(manifest, "https://another.test/app/install.html"));
    }
}
