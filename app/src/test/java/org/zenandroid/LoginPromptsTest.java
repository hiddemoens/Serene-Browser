package org.zenandroid;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callConstructor;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

import androidx.activity.ComponentActivity;
import android.content.Context;
import android.os.Looper;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mozilla.geckoview.Autocomplete;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AutocompleteRequest;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LoginPromptsTest {
    private static final String ORIGIN = "https://example.test";

    private static final class Request<T extends Autocomplete.Option<?>> extends AutocompleteRequest<T> {
        Request(T[] options) {
            super("test", options, null);
        }
    }

    @Test public void passwordFormMustMatchTheVisibleHttpsOrigin() {
        String origin = LoginPrompts.httpsOrigin("https://Login.Example.org:443/form?q=1");
        assertEquals("https://login.example.org", origin);
        assertNull(LoginPrompts.httpsOrigin("https://user@login.example.org"));
        assertNull(LoginPrompts.httpsOrigin("http://login.example.org"));
        assertNull(LoginPrompts.httpsOrigin("about:blank"));

        assertTrue(LoginPrompts.matches(origin, origin, origin + "/submit"));
        assertTrue(LoginPrompts.matches(origin, origin + ":443", ""));
        assertFalse(LoginPrompts.matches(origin, origin, "http://login.example.org"));
        assertFalse(LoginPrompts.matches(origin, origin, "https://example.org/"));
        assertFalse(LoginPrompts.matches(origin, origin, "https://login.example.org.evil.test"));
        assertFalse(LoginPrompts.matches(origin, origin + ":8080", origin));
        assertFalse(LoginPrompts.matches(origin, origin + ":8443", ""));
        assertFalse(LoginPrompts.matches(origin, "https://example.org", origin));
        assertFalse(LoginPrompts.matches(null, origin, origin));
        assertFalse(LoginPrompts.matches(null, null, null));
    }

    @Test public void notNowSkipsPasswordFillUntilLeavingOrReloadingPage() {
        try (var controller = Robolectric.buildActivity(ComponentActivity.class).create()) {
            ComponentActivity activity = controller.get();
            activity.getSharedPreferences("mozilla", Context.MODE_PRIVATE).edit()
                    .putString("account", "test").putString("wrappedLoginKey", "test").commit();
            GeckoSession tab = new GeckoSession();
            var active = new AtomicReference<>(tab);
            var url = new AtomicReference<>(ORIGIN + "/login");
            var sheets = new ArrayList<ZenSheet>();
            var unlock = new AtomicReference<Consumer<Boolean>>();
            ZenChrome ui = new ZenChrome(activity);
            var sync = callConstructor(MozillaSync.class, from(Context.class, activity.getApplicationContext()));
            LoginPrompts prompts = new LoginPrompts(activity, title -> null, view -> {}, sync, active::get, url::get, title -> {
                ZenSheet sheet = new ZenSheet(activity, ui, ZenChrome.TEXT,
                        new SpaceBackdrop(0, new int[0], false, null), false, true,
                        new View(activity), title);
                sheets.add(sheet);
                return sheet;
            }, (cancel, done) -> unlock.set(done), (type, saved) -> fail("No save was selected"), () -> false, (cancel, done) -> done.accept(false));
            controller.start().resume().visible();
            var login = new Autocomplete.LoginEntry.Builder()
                    .guid("login").origin(ORIGIN).username("user").password("example").build();
            var fill = new Autocomplete.LoginSelectOption[]{new Autocomplete.LoginSelectOption(login)};
            var first = new Request<>(fill);
            prompts.onLoginSelect(tab, first);
            ZenSheet sheet = sheets.get(0);
            View notNow = action(sheet, "Not now");
            assertEquals("Not now", notNow.getContentDescription());
            notNow.performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(first.isComplete());
            assertFalse(sheet.isShowing());
            assertNull(unlock.get());

            var refocus = new Request<>(fill);
            prompts.onLoginSelect(tab, refocus);
            assertTrue(refocus.isComplete());
            assertEquals(1, sheets.size());

            var save = new Request<>(new Autocomplete.LoginSaveOption[]{new Autocomplete.LoginSaveOption(login)});
            prompts.onLoginSave(tab, save);
            assertEquals(2, sheets.size());
            sheets.get(1).dismiss();

            GeckoSession otherTab = new GeckoSession();
            active.set(otherTab);
            prompts.onLoginSelect(otherTab, new Request<>(fill));
            assertEquals(3, sheets.size());
            sheets.get(2).dismiss();

            active.set(tab);
            prompts.onPageStart(tab);
            prompts.onLoginSelect(tab, new Request<>(fill));
            assertEquals(4, sheets.size());
            action(sheets.get(3), "Not now").performClick();
            shadowOf(Looper.getMainLooper()).idle();

            url.set(ORIGIN + "/other-login");
            var requiresUnlock = new Request<>(fill);
            prompts.onLoginSelect(tab, requiresUnlock);
            assertEquals(5, sheets.size());
            action(sheets.get(4), "Sign in as user").performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(requiresUnlock.isComplete());
            assertNotNull(unlock.get());
            unlock.get().accept(false);
            assertTrue(requiresUnlock.isComplete());
            prompts.onLoginSelect(tab, new Request<>(fill));
            assertEquals(5, sheets.size());
        }
    }

    private static View action(ZenSheet sheet, String label) {
        var matches = new ArrayList<View>();
        sheet.body.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return matches.stream().filter(view -> label.contentEquals(view.getContentDescription()))
                .findFirst().orElseThrow(() -> new AssertionError("Missing sheet action " + label));
    }
}
