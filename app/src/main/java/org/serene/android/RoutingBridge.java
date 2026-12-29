package org.serene.android;

import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.WebExtension;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

final class RoutingBridge {
    private final BrowserActivity activity;

    RoutingBridge(BrowserActivity activity) {
        this.activity = activity;
    }

    private static final String ROUTING_CHANNEL = "sereneSpaceRouting";
    private WebExtension routingExtension;
    private record RoutingPort(Space space, Tab tab) {}
    private final Map<WebExtension.Port, RoutingPort> routingPorts = new HashMap<>();

    void initialize() {
        BrowserActivity.runtime.getWebExtensionController().ensureBuiltIn("resource://android/assets/space-routing/",
                "space-routing@serene.android").accept(extension -> {
            if (activity.isDestroyed()) return;
            routingExtension = extension;
            for (Space space : activity.store.spaces) {
                SpaceTabs owner = activity.sessionController.sessions.get(space.id);
                if (owner != null) for (Tab tab : owner.tabs) registerRouting(space, tab);
            }
            if (activity.miniBrowser != null) for (Tab tab : activity.miniBrowser.tabs().tabs) registerRouting(activity.miniBrowser.space(), tab);
        }, error -> android.util.Log.w("SereneBrowser", "Could not enable routing for page links", error));
    }

    void refresh(Tab tab) {
        routingPorts.forEach((port, source) -> {
            if (source.tab() == tab) updateRoutingPort(port, source);
        });
    }

    void refreshAll() {
        routingPorts.forEach(this::updateRoutingPort);
    }

    void disconnect() {
        for (WebExtension.Port port : new ArrayList<>(routingPorts.keySet())) port.disconnect();
        routingPorts.clear();
    }

    void registerRouting(Space space, Tab tab) {
        if (routingExtension == null || space == activity.privateSpace) return;
        GeckoSession session = tab.session;
        session.getWebExtensionController().setMessageDelegate(routingExtension, new WebExtension.MessageDelegate() {
            @Override public void onConnect(WebExtension.Port port) {
                if (port.sender.session != session || !port.sender.isTopLevel() || !ROUTING_CHANNEL.equals(port.name)) {
                    port.disconnect();
                    return;
                }
                var connection = new RoutingPort(space, tab);
                routingPorts.put(port, connection);
                port.setDelegate(new WebExtension.PortDelegate() {
                    @Override public void onDisconnect(WebExtension.Port closed) {
                        routingPorts.remove(closed);
                    }

                    @Override public void onPortMessage(Object value, WebExtension.Port sender) {
                        if (!(value instanceof JSONObject message)) return;
                        String url = message.optString("url");
                        boolean active = activity.sessionController.activeWebsiteSession() == session && activity.currentSpace() == space
                                && activity.pageActions.linkPreview == null && activity.fullscreenSession == null;
                        boolean glance = active && activity.tabNavigation.autoGlanceEnabled(space, tab) && externalGlanceLink(tab.url, url);
                        Space target = active && activity.tabNavigation.handlesPageRouting(space, tab) ? activity.tabNavigation.routingTarget(url, false) : null;
                        boolean routed = target != null && target != space;
                        try {
                            sender.postMessage(new JSONObject().put("id", message.optInt("id"))
                                    .put("handled", glance || routed));
                        } catch (JSONException failure) {
                            throw new IllegalStateException(failure);
                        }
                        if (glance) activity.pageActions.showLinkPreview(tab, url);
                        else if (routed) activity.tabNavigation.openRoutedTab(target, url, activity.tabNavigation.routeContainer(target, tab.containerId),
                                activity.browser.takeRecentTap(session));
                    }
                });
                updateRoutingPort(port, connection);
            }
        }, ROUTING_CHANNEL);
    }

    private void updateRoutingPort(WebExtension.Port port, RoutingPort source) {
        try {
            JSONArray rules = new JSONArray();
            if (activity.tabNavigation.handlesPageRouting(source.space(), source.tab())) {
                for (SpaceRouting.Rule rule : activity.store.routing.rules) {
                    Space destination = activity.tabNavigation.spaceById(rule.destination());
                    if (destination == null && !SpaceRouting.CURRENT.equals(rule.destination())) continue;
                    rules.put(new JSONObject().put("matchType", rule.match().key).put("reference", rule.reference())
                            .put("route", destination != null && destination != source.space()));
                }
            }
            port.postMessage(new JSONObject().put("rules", rules)
                    .put("autoGlance", activity.tabNavigation.autoGlanceEnabled(source.space(), source.tab())));
        } catch (JSONException failure) {
            throw new IllegalStateException(failure);
        }
    }

    void setSplitResizeScrollbars(boolean resizing) {
        GeckoSession first = activity.firstPane.getSession();
        GeckoSession second = activity.secondPane.getSession();
        try {
            JSONObject message = new JSONObject().put("splitResizing", resizing);
            for (var entry : routingPorts.entrySet()) {
                GeckoSession session = entry.getValue().tab().session;
                if (session == first || session == second) entry.getKey().postMessage(message);
            }
        } catch (JSONException failure) {
            throw new IllegalStateException(failure);
        }
    }

    void saveRouting() {
        activity.store.saveRouting();
        refreshAll();
        activity.show(BrowserActivity.Screen.ROUTING);
    }
}
