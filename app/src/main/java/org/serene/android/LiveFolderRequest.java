package org.serene.android;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.WebExtension;

import java.util.List;
import java.util.function.BiConsumer;
import java.io.IOException;

/** A short-lived, undisplayed session keeps source requests in the Space's cookie jar. */
final class LiveFolderRequest implements WebExtension.MessageDelegate, WebExtension.PortDelegate, LiveFolderLoader.Request {
    private static final String MARKER = "#serene-live-folder-fetch";
    private final GeckoSession session;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final BiConsumer<JSONArray, String> complete;
    private final List<String> urls;
    private final Runnable timeout;
    private final String page;
    private final boolean github;
    private final PinIntegrations.Target preview;
    private WebExtension.Port channel;
    private boolean closed;
    private final boolean waitForLoad;

    LiveFolderRequest(GeckoRuntime runtime, String container, String source, List<String> urls,
                      BiConsumer<JSONArray, String> complete) {
        this(runtime, container, source, urls, null, false, complete);
    }

    static LiveFolderRequest preview(GeckoRuntime runtime, String container, PinIntegrations.Target target, boolean waitForLoad,
                                     BiConsumer<JSONArray, String> complete) {
        return new LiveFolderRequest(runtime, container, target.page(), List.of(target.resource()), target, waitForLoad, complete);
    }

    private LiveFolderRequest(GeckoRuntime runtime, String container, String source, List<String> urls,
                              PinIntegrations.Target preview, boolean waitForLoad, BiConsumer<JSONArray, String> complete) {
        this.urls = urls;
        this.waitForLoad = waitForLoad;
        this.preview = preview;
        github = source == null;
        page = (github ? "https://github.com/" : source.split("#", 2)[0]) + MARKER;
        this.complete = complete;
        String label = preview == null ? "Live Folder" : preview.provider().label;
        timeout = () -> finish(null, label + " request timed out. Try again.");
        boolean calendar = preview != null && preview.provider() == PinIntegrations.Provider.CALENDAR;
        boolean gmail = preview != null && preview.provider() == PinIntegrations.Provider.GMAIL;
        var settings = new GeckoSessionSettings.Builder().contextId(container);
        if (calendar || gmail) settings.userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
                .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP);
        session = new GeckoSession(settings.build());
        session.getSettings().setAllowJavascript(calendar || waitForLoad);
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession session, LoadRequest request) {
                boolean allowed = page.equals(request.uri);
                if (preview != null && request.isRedirect && !allowed) {
                    String error = gmail ? gmailRedirectMessage(request.uri)
                            : "Sign in to " + label + " in this Container.";
                    handler.post(() -> finish(null, error));
                } else if (preview == null && !github && request.isRedirect) {
                    try {
                        LiveFolders.webAddress(request.uri);
                        allowed = !page.startsWith("https:") || request.uri.startsWith("https:");
                    } catch (IOException invalid) {
                        finish(null, "The feed redirected to an invalid address");
                    }
                }
                return GeckoResult.fromValue(allowed ? AllowOrDeny.ALLOW : AllowOrDeny.DENY);
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStop(GeckoSession session, boolean success) {
                if (!success) finish(null, gmail ? "Could not load Gmail Peek. Try again."
                        : "Could not load " + label + ". Check your sign-in in this Container.");
            }
        });
        handler.postDelayed(timeout, 30000);
        runtime.getWebExtensionController().ensureBuiltIn("resource://android/assets/live-folders/",
                "live-folders@serene.android").accept(extension -> handler.post(() -> {
            if (closed) return;
            session.getWebExtensionController().setMessageDelegate(extension, this, "sereneLiveFolders");
            session.open(runtime);
            session.loadUri(page);
        }), failure -> handler.post(() -> finish(null, "Could not start the " + label + " request. Try again.")));
    }

    private static String gmailRedirectMessage(String address) {
        Uri destination = Uri.parse(address);
        if ("https".equals(destination.getScheme()) && "accounts.google.com".equals(destination.getHost())) {
            Log.d("SereneBrowser", "Gmail Peek redirected to Google Accounts");
            return "Sign in to Gmail in this Container.";
        }
        Log.d("SereneBrowser", "Gmail Peek received an unexpected page redirect");
        return "Gmail redirected the preview to an unexpected page.";
    }

    @Override public void onConnect(WebExtension.Port port) {
        if (closed || port.sender.session != session || !port.sender.isTopLevel()
                || !allowedSender(port.sender.url) || !"sereneLiveFolders".equals(port.name) || channel != null) {
            port.disconnect();
            return;
        }
        channel = port;
        port.setDelegate(this);
        try {
            port.postMessage(new JSONObject().put("github", github).put("waitForLoad", waitForLoad)
                    .put("preview", preview == null ? "" : preview.provider().name()).put("urls",
                    github || preview != null ? new JSONArray(urls) : new JSONArray().put(port.sender.url.split("#", 2)[0])));
        } catch (JSONException invalid) {
            finish(null, "Could not prepare the Live Folder request");
        }
    }

    @Override public void onPortMessage(Object message, WebExtension.Port port) {
        if (closed || channel != port) return;
        if (!(message instanceof JSONObject result)) {
            finish(null, "The source returned an unreadable response");
            return;
        }
        String error = result.optString("error");
        if (!error.isEmpty()) {
            finish(null, error);
            return;
        }
        JSONArray responses = result.optJSONArray("responses");
        if (responses == null || responses.length() != (github ? urls.size() : 1)) {
            finish(null, "The source returned an incomplete response");
            return;
        }
        for (int i = 0; i < responses.length(); i++) {
            if (!(responses.opt(i) instanceof String body) || body.length() > LiveFolders.MAX_BYTES) {
                finish(null, "Live Folder response exceeds the 5 MB limit");
                return;
            }
        }
        finish(responses, null);
    }

    @Override public void onDisconnect(WebExtension.Port port) {
        if (!closed && port == channel) finish(null, "Source connection closed. Refresh to retry.");
    }

    private boolean allowedSender(String address) {
        if (github || preview != null) return page.equals(address);
        try {
            LiveFolders.webAddress(address);
            return address.endsWith(MARKER) && (!page.startsWith("https:") || address.startsWith("https:"));
        } catch (IOException invalid) {
            return false;
        }
    }

    private void finish(JSONArray responses, String error) {
        if (closed) return;
        close();
        complete.accept(responses, error);
    }

    @Override public void close() {
        closed = true;
        handler.removeCallbacks(timeout);
        if (channel != null) channel.disconnect();
        if (session.isOpen()) session.close();
    }
}
