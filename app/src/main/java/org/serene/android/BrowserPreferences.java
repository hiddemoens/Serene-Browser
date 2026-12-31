package org.serene.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;

import java.util.Map;
import java.util.TreeMap;

/** Device-local preferences. Desktop changes never overwrite phone display choices. */
final class BrowserPreferences {
    static final String SIDEBAR_TOOLBAR = "sidebarToolbar";
    static final String MOBILE_VIEW = "mobileView";
    static final String APP_LINK_BROWSER = "";
    private static final String APP_LINK_CHOICE = "appLinkChoice.";
    private final SharedPreferences prefs;

    BrowserPreferences(Context context) {
        prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE);
    }

    boolean toolbarAtTop(boolean sidebar) {
        return sidebar ? choice(SIDEBAR_TOOLBAR) == 0 : choice("toolbar") == 1;
    }

    int choice(String key) { return prefs.getInt(key, 0); }
    boolean enabled(String key, boolean fallback) { return prefs.getBoolean(key, fallback); }
    void choose(String key, int index) { prefs.edit().putInt(key, index).apply(); }
    void enable(String key, boolean value) { prefs.edit().putBoolean(key, value).apply(); }

    private static String appLinkPrefix(String spaceId) {
        return APP_LINK_CHOICE + Uri.encode(spaceId) + "/";
    }

    String appLinkChoice(String spaceId, String host) {
        return prefs.getString(appLinkPrefix(spaceId) + host, null);
    }

    void setAppLinkChoice(String spaceId, String host, String choice) {
        prefs.edit().putString(appLinkPrefix(spaceId) + host, choice).apply();
    }

    Map<String, String> appLinkChoices(String spaceId) {
        String prefix = appLinkPrefix(spaceId);
        Map<String, String> choices = new TreeMap<>();
        prefs.getAll().forEach((key, value) -> {
            if (key.startsWith(prefix) && value instanceof String choice) {
                choices.put(key.substring(prefix.length()), choice);
            }
        });
        return choices;
    }

    int sidebarWidthDp() {
        // Older builds stored a separate width even when only floating was resized.
        return prefs.getInt("sidebarWidthDp", choice("floatingSidebarWidthDp"));
    }

    void setSidebarWidthDp(int width) {
        prefs.edit().putInt("sidebarWidthDp", width).remove("floatingSidebarWidthDp").apply();
    }

    boolean mobileView() {
        return enabled(MOBILE_VIEW, choice("workspaceSidebar") == 2);
    }

    void loadHardwareShortcuts(HardwareShortcuts shortcuts) {
        shortcuts.read(prefs.getString("hardwareShortcuts", null));
    }

    void saveHardwareShortcuts(HardwareShortcuts shortcuts) {
        prefs.edit().putString("hardwareShortcuts", shortcuts.write()).apply();
    }

    WorkspaceStore.Space privateSpace(String containerId) {
        WorkspaceStore.Space space = new WorkspaceStore.Space("private", "Private", containerId, 2);
        String saved = prefs.getString("privateSpaceTheme", null);
        if (saved != null) {
            try {
                space.theme = new JSONObject(saved);
                space.gradient = DesktopSpaces.gradient(space.theme);
                space.texture = SpaceTexture.read(space.theme);
            } catch (JSONException ignored) {}
        }
        return space;
    }

    void savePrivateTheme(WorkspaceStore.Space space) {
        prefs.edit().putString("privateSpaceTheme", space.theme == null ? null : space.theme.toString()).apply();
    }

    void removeSpaceOverrides(WorkspaceStore.Space space) {
        var editor = prefs.edit().remove("palette." + space.id).remove("texture." + space.id)
                .remove("art." + space.id);
        for (String host : appLinkChoices(space.id).keySet()) editor.remove(appLinkPrefix(space.id) + host);
        editor.apply();
    }

    boolean light(Context context) {
        return switch (choice("theme")) {
            case 1 -> true;
            case 2 -> (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_NO;
            default -> false;
        };
    }

    int hapticStrength() {
        int previous = switch (choice("haptics")) {
            case 1 -> 7;
            case 2 -> 0;
            default -> 3;
        };
        return prefs.getInt("hapticStrength", previous);
    }

    int columns() { return switch (choice("columns")) { case 1 -> 3; case 2 -> 5; default -> 4; }; }
    int palette(WorkspaceStore.Space space) {
        int override = choice("palette." + space.id);
        return override == 0 ? space.color : override - 1;
    }

    int[] gradient(WorkspaceStore.Space space) {
        return choice("palette." + space.id) == 0 ? space.gradient : new int[0];
    }

    SpaceTexture texture(WorkspaceStore.Space space) {
        return switch (choice("texture." + space.id)) {
            case 1 -> SpaceTexture.NONE;
            case 2 -> new SpaceTexture("grain", .55f);
            case 3 -> new SpaceTexture("sand", .55f);
            case 4 -> new SpaceTexture("denim", .55f);
            case 5 -> new SpaceTexture("tweed", .55f);
            default -> space.texture;
        };
    }

    void applyRuntime(GeckoRuntime runtime) {
        GeckoRuntimeSettings settings = runtime.getSettings();
        settings.setPreferredColorScheme(switch (choice("websiteTheme")) {
            case 1 -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT;
            case 2 -> GeckoRuntimeSettings.COLOR_SCHEME_DARK;
            default -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM;
        });
        int scale = choice("textSize");
        settings.setAutomaticFontSizeAdjustment(scale == 0);
        if (scale != 0) settings.setFontSizeFactor(new float[]{1f, .85f, 1f, 1.15f, 1.3f, 1.5f}[scale]);
        settings.setForceUserScalableEnabled(enabled("zoom", false));
        settings.setWebFontsEnabled(enabled("fonts", true));
        settings.setGlobalPrivacyControl(enabled("gpc", false));
        settings.setAllowInsecureConnections(enabled("https", false)
                ? GeckoRuntimeSettings.HTTPS_ONLY : GeckoRuntimeSettings.ALLOW_ALL);
        boolean strict = choice("tracking") == 1;
        int cookieBehavior = choice("cookies") == 1 ? ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY
                : ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS;
        settings.getContentBlocking()
                .setAntiTracking(strict ? ContentBlocking.AntiTracking.STRICT : ContentBlocking.AntiTracking.DEFAULT)
                .setEnhancedTrackingProtectionLevel(strict ? ContentBlocking.EtpLevel.STRICT : ContentBlocking.EtpLevel.DEFAULT)
                .setEnhancedTrackingProtectionCategory(strict ? ContentBlocking.EtpCategory.STRICT : ContentBlocking.EtpCategory.STANDARD)
                .setCookieBehavior(cookieBehavior)
                .setCookieBehaviorPrivateMode(cookieBehavior);
    }

    boolean desktopFor(String url, boolean privateMode) {
        boolean fallback = enabled("desktop", false);
        String host = privateMode ? null : AdBlocking.host(url);
        return host == null ? fallback : enabled("desktop." + host, fallback);
    }

    void rememberDesktop(String url, boolean privateMode, boolean desktop) {
        if (privateMode) return;
        String host = AdBlocking.host(url);
        if (host != null) enable("desktop." + host, desktop);
    }

    void applySession(GeckoSession session, boolean desktop) {
        GeckoSessionSettings settings = session.getSettings();
        settings.setAllowJavascript(enabled("javascript", true));
        settings.setUseTrackingProtection(true);
        settings.setSuspendMediaWhenInactive(!enabled("backgroundAudio", true));
        settings.setUserAgentMode(desktop ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                : GeckoSessionSettings.USER_AGENT_MODE_MOBILE);
        settings.setViewportMode(desktop ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                : GeckoSessionSettings.VIEWPORT_MODE_MOBILE);
    }
}
