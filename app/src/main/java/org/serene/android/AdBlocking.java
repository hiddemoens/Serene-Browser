package org.serene.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.WebExtension;

import java.net.IDN;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

final class AdBlocking implements WebExtension.MessageDelegate, WebExtension.PortDelegate {
    private static final String CHANNEL = "sereneAdBlocking";
    private final SharedPreferences preferences;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebExtension.Port port;
    private int revision;
    private int acknowledgedRevision = -1;
    private Runnable pendingReload;
    private final Runnable reloadTimeout = () -> pendingReload = null;

    AdBlocking(Context context) {
        preferences = context.getSharedPreferences("adBlocking", Context.MODE_PRIVATE);
    }

    void install(GeckoRuntime runtime) {
        var controller = runtime.getWebExtensionController();
        controller.ensureBuiltIn("resource://android/assets/ublock-origin/", "ublock-origin@serene.browser")
                .accept(extension -> {
                    extension.setMessageDelegate(this, CHANNEL);
                    if (!extension.metaData.allowedInPrivateBrowsing) {
                        controller.setAllowedInPrivateBrowsing(extension, true)
                                .accept(ignored -> {}, AdBlocking::logFailure);
                    }
                }, AdBlocking::logFailure);
    }

    boolean enabled() {
        return preferences.getBoolean("enabled", true);
    }

    void setEnabled(boolean enabled, Runnable reload) {
        preferences.edit().putBoolean("enabled", enabled).apply();
        publishChange(reload);
    }

    Set<String> pausedHosts() {
        return new TreeSet<>(preferences.getStringSet("pausedHosts", Set.of()));
    }

    void setPaused(String host, boolean paused, Runnable reload) {
        Set<String> hosts = pausedHosts();
        boolean changed = paused ? hosts.add(host) : hosts.remove(host);
        if (!changed) return;
        preferences.edit().putStringSet("pausedHosts", hosts).apply();
        publishChange(reload);
    }

    static String host(String url) {
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return null;
        String host = uri.getHost();
        if (host == null || host.isEmpty()) return null;
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1).toLowerCase(Locale.ROOT);
        }
        try {
            String canonical = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            if (canonical.endsWith(".")) canonical = canonical.substring(0, canonical.length() - 1);
            return canonical.isEmpty() ? null : canonical;
        } catch (IllegalArgumentException invalidHost) {
            return null;
        }
    }

    @Override public void onConnect(WebExtension.Port connected) {
        if (connected.sender.session != null || !CHANNEL.equals(connected.name)) {
            connected.disconnect();
            return;
        }
        if (port != null) port.disconnect();
        port = connected;
        acknowledgedRevision = -1;
        connected.setDelegate(this);
        sendSettings();
    }

    @Override public void onDisconnect(WebExtension.Port closed) {
        if (port == closed) port = null;
    }

    @Override public void onPortMessage(Object value, WebExtension.Port sender) {
        if (port != sender || !(value instanceof JSONObject message)
                || message.optInt("revision", -1) != revision || acknowledgedRevision == revision) return;
        acknowledgedRevision = revision;
        handler.removeCallbacks(reloadTimeout);
        Runnable reload = pendingReload;
        pendingReload = null;
        if (reload != null) reload.run();
    }

    private void publishChange(Runnable reload) {
        revision++;
        pendingReload = reload;
        handler.removeCallbacks(reloadTimeout);
        if (reload != null) handler.postDelayed(reloadTimeout, 5000);
        sendSettings();
    }

    private void sendSettings() {
        if (port == null) return;
        try {
            port.postMessage(new JSONObject().put("revision", revision).put("enabled", enabled())
                    .put("pausedHosts", new JSONArray(pausedHosts())));
        } catch (JSONException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void logFailure(Throwable failure) {
        Log.w("SereneAdBlocking", "Could not start uBlock Origin", failure);
    }
}
