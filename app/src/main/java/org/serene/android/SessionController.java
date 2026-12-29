package org.serene.android;

import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.graphics.PointF;
import androidx.browser.customtabs.CustomTabsCallback;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.TranslationsController.SessionTranslation;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

final class SessionController {
    private final BrowserActivity activity;

    private final Runnable saveLayout;

    SessionController(BrowserActivity activity) {
        this.activity = activity;
        saveLayout = () -> activity.store.save();
    }

    final HashMap<String, SpaceTabs> sessions = new HashMap<>();
    SpaceTabs tabs() {
        return activity.miniBrowser == null ? tabsFor(activity.currentSpace()) : activity.miniBrowser.tabs();
    }

    SpaceTabs tabsFor(Space space) {
        return sessions.computeIfAbsent(space.id, id -> new SpaceTabs());
    }

    boolean isMiniTab(Tab tab) {
        return activity.miniBrowser != null && activity.miniBrowser.tabs().tabs.contains(tab);
    }

    private SpaceTabs tabOwner(Space space, Tab tab) {
        if (isMiniTab(tab)) return activity.miniBrowser.tabs();
        SpaceTabs owner = sessions.get(space.id);
        return owner != null && owner.tabs.contains(tab) ? owner : null;
    }

    Tab current() {
        return tabs().selected;
    }

    GeckoSession activeWebsiteSession() {
        return activity.foreground && activity.screen == Screen.PAGE && !activity.spaceAccess.spaceLocks.requiresUnlock(activity.currentSpace()) && current() != null
                ? current().session : null;
    }

    Tab createTab(Space space, String url, String containerId) {
        GeckoSession session = new GeckoSession(new GeckoSessionSettings.Builder()
                .usePrivateMode(space == activity.privateSpace).contextId(containerId).build());
        session.setPromptDelegate(activity.formPrompts);
        session.setPermissionDelegate(activity.websitePermissions);
        Tab tab = new Tab(session, containerId, url);
        session.setTranslationsSessionDelegate(new SessionTranslation.Delegate() {
            @Override public void onTranslationStateChange(GeckoSession session,
                                                            SessionTranslation.TranslationState state) {
                tab.translation = state;
            }
        });
        activity.routingBridge.registerRouting(space, tab);
        tab.desktop = activity.prefs.enabled("desktop", false);
        activity.prefs.applySession(session, tab.desktop);
        session.setScrollDelegate(new GeckoSession.ScrollDelegate() {
            @Override public void onScrollChanged(GeckoSession session, int x, int y) {
                tab.scrollY = Math.max(0, y);
            }
        });
        session.setCompositorScrollDelegate(new GeckoSession.CompositorScrollDelegate() {
            @Override public void onScrollChanged(GeckoSession session, GeckoSession.ScrollPositionUpdate update) {
                if (current() == tab) activity.pageControls.updateBarOnScroll(update);
            }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(
                    GeckoSession session, LoadRequest request) {
                if (!request.isRedirect || request.isDirectNavigation) {
                    tab.userStartedAppLinkNavigation = request.hasUserGesture && !request.isDirectNavigation;
                }
                if (activeWebsiteSession() != session || activity.pageActions.linkPreview != null || request.isDirectNavigation) return null;
                if (!request.isRedirect) {
                    tab.downloadOrigin = request.hasUserGesture ? activity.browser.takeRecentTap(session) : null;
                }
                if (!request.hasUserGesture && !request.isRedirect) return null;
                ExternalAppLink link = ExternalAppLink.parse(request.uri);
                if (link == null) return null;
                if (link.webLink()) return activity.appLinks.handleWebAppLink(tab, link, request.isRedirect);
                if (request.hasUserGesture && !request.isRedirect && link.fallback() == null) {
                    if (!activity.appLinks.startExternalApp(link.intent())) activity.appLinks.showAppLinkFallback(session, link);
                    return GeckoResult.deny();
                }
                return activity.appLinks.askToOpenApp(tab, link, link.webApp(activity));
            }

            @Override public void onLocationChange(GeckoSession session, String url,
                    java.util.List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                    Boolean hasUserGesture) {
                if (url == null) return;
                if (activity.screen == Screen.PAGE && current() == tab && !url.equals(tab.url)) activity.dismissSheet();
                boolean wasStandalone = tab.standalone();
                tab.url = url;
                if (activity.screen == Screen.PAGE && current() == tab && wasStandalone != tab.standalone()) activity.pageControls.positionBar(Screen.PAGE);
                if (activity.pageActions.linkPreview != null && activity.pageActions.linkPreview.session == session) activity.pageActions.linkPreview.setAddress(url);
                if (current() == tab && !activity.address.hasFocus()) activity.pageControls.updateToolbar();
            }

            @Override public void onCanGoBack(GeckoSession session, boolean canGoBack) {
                tab.canGoBack = canGoBack;
            }

            @Override public void onCanGoForward(GeckoSession session, boolean canGoForward) {
                tab.canGoForward = canGoForward;
            }

            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession session, String uri) {
                SpaceTabs owner = tabOwner(space, tab);
                if (owner == null || uri == null || !activity.prefs.enabled("newWindows", true))
                    return GeckoResult.fromValue(null);
                boolean foregroundTab = activity.foreground && activity.currentSpace() == space && current() == tab
                        && activity.screen == Screen.PAGE && activity.pageActions.linkPreview == null;
                boolean startsBlank = uri.isEmpty() || BrowserActivity.BLANK.equals(uri);
                if (startsBlank ? !foregroundTab : !isWebUrl(uri)) return GeckoResult.fromValue(null);
                if (foregroundTab && activity.fullscreenSession == null && activity.tabNavigation.autoGlanceEnabled(space, tab)
                        && externalGlanceLink(tab.url, uri)) {
                    Tab preview = createTab(space, uri, containerId);
                    preview.opener = new TabOpener(space.id, tab.id);
                    preview.desktop = tab.desktop;
                    activity.prefs.applySession(preview.session, preview.desktop);
                    activity.hideKeyboard();
                    activity.pageActions.presentLinkPreview(tab, preview, uri);
                    return GeckoResult.fromValue(preview.session);
                }
                boolean mini = isMiniTab(tab);
                Space route = mini || startsBlank || space == activity.privateSpace || tab.standalone()
                        ? null : activity.tabNavigation.routingTarget(uri, false);
                Space destination = route == null ? space : route;
                // Leave Gecko's original request in its source Space when authentication would be needed.
                if (activity.spaceAccess.spaceLocks.requiresUnlock(destination)) destination = space;
                String context = containerId.equals(space.containerId) ? destination.containerId : containerId;
                SpaceTabs destinationTabs = mini ? owner : activity.tabNavigation.restoreRoutingDestination(destination);
                Tab child = createTab(destination, startsBlank ? BrowserActivity.BLANK : uri, context);
                child.opener = new TabOpener(space.id, tab.id);
                if (foregroundTab) child.downloadOrigin = activity.browser.takeRecentTap(session);
                destinationTabs.tabs.add(child);
                if (foregroundTab) {
                    activity.pageActions.closeFinder();
                    activity.hideKeyboard();
                    if (!mini && activity.privateSpace == null) activity.store.active = destination;
                    activity.splitController.attachTab(child);
                    if (destination != space) activity.toast("New tab opened in " + destination.name);
                }
                return GeckoResult.fromValue(child.session);
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onSessionStateChange(GeckoSession session, GeckoSession.SessionState state) {
                if (!session.getSettings().getUsePrivateMode() && tabOwner(space, tab) != null && !state.isEmpty()) {
                    tab.sessionState = new GeckoSession.SessionState(state);
                    if (isMiniTab(tab)) return;
                    // History and scroll updates can arrive after the page-load snapshot.
                    activity.root.removeCallbacks(activity.saveTabState);
                    activity.root.postDelayed(activity.saveTabState, 500L);
                }
            }

            @Override public void onPageStart(GeckoSession session, String url) {
                if (isMiniTab(tab) && current() == tab) {
                    activity.miniBrowser.notifyClient(CustomTabsCallback.NAVIGATION_STARTED);
                }
                tab.documentGeneration++;
                tab.translation = null;
                tab.installableApp = null;
                activity.formPrompts.onPageStart(session);
                tab.scrollY = 0;
                tab.hasPainted = false;
                tab.loadSucceeded = false;
                tab.loading = true;
                tab.loadProgress = 0;
                if (activity.screen == Screen.PAGE && current() == tab) {
                    if (activity.browser.getSession() != session) activity.show(Screen.PAGE);
                    activity.pageControls.leaveFullscreen();
                    activity.dismissSheet();
                    activity.pageControls.toolbarScroll.reset(0);
                    activity.pageControls.setBarHidden(false, true);
                    activity.pageControls.updatePageBackground();
                }
                if (current() == tab) activity.pageControls.updateSearchLoadOutline();
            }

            @Override public void onProgressChange(GeckoSession session, int value) {
                tab.loadProgress = value;
                if (tab == activity.pageControls.animatedPageLoad && tab.documentGeneration >= activity.pageControls.animatedPageGeneration) {
                    activity.searchLoadOutline.setPageRefreshProgress(value);
                    activity.hiddenSidebarRefreshOutline.setPageRefreshProgress(value);
                }
                if (current() == tab) activity.pageControls.updateSearchLoadOutline();
            }

            @Override public void onPageStop(GeckoSession session, boolean success) {
                if (isMiniTab(tab) && current() == tab) {
                    activity.miniBrowser.notifyClient(success ? CustomTabsCallback.NAVIGATION_FINISHED
                            : CustomTabsCallback.NAVIGATION_FAILED);
                }
                tab.userStartedAppLinkNavigation = false;
                tab.loadSucceeded = success;
                tab.loading = false;
                tab.loadProgress = 100;
                if (tab == activity.pageControls.animatedPageLoad && tab.documentGeneration >= activity.pageControls.animatedPageGeneration) {
                    activity.pageControls.animatedPageLoad = null;
                    activity.searchLoadOutline.finishPageRefresh(success);
                    activity.hiddenSidebarRefreshOutline.finishPageRefresh(success);
                }
                if (current() == tab) activity.pageControls.updateSearchLoadOutline();
                if (success) {
                    tab.downloadOrigin = null;
                    tab.hasPainted = true;
                    if (current() == tab) activity.pageControls.scheduleSiteColor();
                }
                if (!success || tabOwner(space, tab) == null || !isWebUrl(tab.url)) return;
                if (session.getSettings().getUsePrivateMode()) return;
                rememberVisit(tab);
                if (activity.screen == Screen.SPACE && space == activity.store.active && !activity.address.hasFocus()) activity.show(activity.screen);
                else if (activity.screen == Screen.PAGE && space == activity.store.active && activity.workspaceSidebar.isShown())
                    activity.sidebarController.updateWorkspaceSidebar();
            }
        });
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onWebAppManifest(GeckoSession session, org.json.JSONObject manifest) {
                if (space != activity.privateSpace) tab.installableApp = WebsiteApp.fromManifest(manifest, tab.url);
            }

            @Override public void onExternalResponse(GeckoSession session, org.mozilla.geckoview.WebResponse response) {
                if (tabOwner(space, tab) != null) {
                    PointF origin = tab.downloadOrigin;
                    tab.downloadOrigin = null;
                    if (origin == null) origin = activity.browser.takeRecentTap(session);
                    activity.websiteDownloads.save(response, session.getSettings().getUsePrivateMode() ? tab.containerId : null,
                            origin);
                } else WebsiteDownloads.discard(response);
            }

            @Override public void onFirstContentfulPaint(GeckoSession session) {
                tab.hasPainted = true;
                if (current() == tab) activity.pageControls.scheduleSiteColor();
            }

            @Override public void onCloseRequest(GeckoSession session) {
                if (activity.pageActions.linkPreview != null && activity.pageActions.linkPreview.session == session) {
                    activity.pageActions.dismissLinkPreview();
                } else if (tab.opener != null) {
                    SpaceTabs owner = tabOwner(space, tab);
                    if (owner != null) activity.tabNavigation.closeWebsiteTab(space, owner, tab);
                }
            }

            @Override public void onFullScreen(GeckoSession session, boolean fullscreen) {
                if (fullscreen) {
                    if (activity.screen == Screen.PAGE && current() == tab && activity.browser.getSession() == session) {
                        activity.pageControls.setFullscreen(session);
                    } else if (session.isOpen()) {
                        session.exitFullScreen();
                    }
                } else if (activity.fullscreenSession == session) {
                    activity.pageControls.setFullscreen(null);
                }
            }

            @Override public void onCrash(GeckoSession session) {
                if (activity.fullscreenSession == session) activity.pageControls.setFullscreen(null);
            }

            @Override public void onKill(GeckoSession session) {
                if (activity.fullscreenSession == session) activity.pageControls.setFullscreen(null);
                // A background kill can be reported after the activity resumes.
                if (activity.resumed && current() == tab) activity.root.post(() -> {
                    if (activity.resumed && current() == tab) activity.restoreVisiblePage();
                });
            }

            @Override public void onTitleChange(GeckoSession session, String title) {
                tab.title = title == null ? "" : title;
            }

            @Override public void onContextMenu(GeckoSession session, int x, int y, ContextElement element) {
                if (activeWebsiteSession() == session && activity.pageActions.linkPreview == null && activity.fullscreenSession == null) {
                    // Gecko reports CSS screen coordinates. Views use physical screen pixels.
                    activity.pageActions.showPageContextMenu(tab, activity.ui.dp(x), activity.ui.dp(y), element);
                }
            }
        });
        return tab;
    }

    void rememberVisit(Tab tab) {
        activity.siteIcons.visited(tab.url);
        if (activity.prefs.enabled("history", true)) {
            activity.store.visited(new Shortcut(activity.tabTitle(tab), tab.url, tab.containerId));
            activity.sync.visited(activity.tabTitle(tab), tab.url);
        }
        snapshotTabs();
        activity.scheduleChanges();
    }

    void assignTabId(Tab tab, String id) {
        assignTabId(activity.currentSpace(), tab, id);
    }

    void assignTabId(Space space, Tab tab, String id) {
        TabSplit split = space.splits.stream().filter(pair -> pair.contains(tab.id)).findFirst().orElse(null);
        if (split != null && !tab.id.equals(id)) {
            space.splits.remove(split);
            String first = split.first().equals(tab.id) ? id : split.first();
            String second = split.second().equals(tab.id) ? id : split.second();
            space.splits.add(new TabSplit(split.id(), first, second, split.grid(), split.ratio()));
        }
        tab.id = id;
    }

    TabSplit splitFor(Tab tab) {
        if (tab == null || activity.privateSpace != null) return null;
        return activity.store.active.splits.stream().filter(split -> split.contains(tab.id)).findFirst().orElse(null);
    }

    Tab findTab(String id) {
        return tabs().tabs.stream().filter(tab -> tab.id.equals(id)).findFirst().orElse(null);
    }

    void loadTab(Tab tab) {
        activity.currentSpace().unloadedTabs.remove(tab.id);
        if (!tab.session.isOpen()) {
            tab.session.open(BrowserActivity.runtime);
            if (tab.sessionState != null) tab.session.restoreState(tab.sessionState);
            else if (isWebUrl(tab.url)) tab.session.loadUri(tab.url);
        }
    }

    void restoreSpace() {
        if (activity.miniBrowser != null) return;
        Space space = activity.store.active;
        if (tabs().tabs.isEmpty()) {
            for (Shortcut page : space.pages) {
                restoreTab(space, page);
            }
        }
        if (tabs().tabs.isEmpty()) activity.tabNavigation.openTab(BrowserActivity.BLANK, space.containerId);
        else {
            if (current() == null)
                tabs().selected = tabs().tabs.get(Math.max(0, Math.min(space.selected, tabs().tabs.size() - 1)));
            if (!space.unloadedTabs.contains(current().id)) activity.tabNavigation.select(current());
            else {
                activity.splitController.releasePanes();
                activity.pageControls.updateToolbar();
            }
        }
    }

    Tab restoreTab(Space space, Shortcut page) {
        if (!isWebUrl(page.url())) return null;
        SpaceTabs owner = tabsFor(space);
        Tab tab = createTab(space, page.url(), page.containerId());
        // A saved Essential uses the tile's ID even after navigation changes its URL.
        if (owner.essentialTab(page) == null) tab.id = page.id();
        tab.title = page.title();
        String serialized = space.tabStates.get(page.id());
        if (serialized != null) {
            GeckoSession.SessionState state = GeckoSession.SessionState.fromString(serialized);
            if (state != null && !state.isEmpty()) tab.sessionState = state;
        }
        owner.tabs.add(tab);
        return tab;
    }

    void snapshotTabs() {
        captureTabs();
        activity.store.save();
    }

    void snapshotAfterSwitch() {
        captureTabs();
        // Keep the model current for rendering, but serialize after this frame's traversal.
        activity.root.post(saveLayout);
    }

    private void captureTabs() {
        activity.root.removeCallbacks(saveLayout);
        activity.root.removeCallbacks(activity.saveTabState);
        for (Space space : activity.store.spaces) {
            SpaceTabs owner = sessions.get(space.id);
            if (owner == null) continue;
            var previousPages = new ArrayList<>(space.pages);
            var openIds = new java.util.HashSet<String>();
            for (Tab tab : owner.tabs) openIds.add(tab.id);
            space.splits.removeIf(split -> !openIds.contains(split.first()) || !openIds.contains(split.second()));
            space.pages.clear();
            space.selected = 0;
            for (Tab tab : owner.tabs) {
                Shortcut page;
                if (isWebUrl(tab.url)) {
                    page = new Shortcut(tab.id, activity.tabTitle(tab), tab.url, tab.containerId);
                } else {
                    if (space.splits.stream().noneMatch(split -> split.contains(tab.id))) continue;
                    // Gecko can report an internal URL while a split member is being restored.
                    page = previousPages.stream().filter(saved -> saved.id().equals(tab.id)).findFirst().orElse(null);
                    if (page == null) continue;
                }
                if (tab == owner.selected) space.selected = space.pages.size();
                space.pages.add(page);
                space.recentlyClosed.removeIf(closed -> closed.id().equals(tab.id));
                if (tab.sessionState != null) space.tabStates.put(tab.id, tab.sessionState.toString());
                else space.tabStates.remove(tab.id);
            }
            var retained = new java.util.HashSet<String>();
            for (Shortcut page : space.pages) retained.add(page.id());
            space.unloadedTabs.retainAll(retained);
            for (Shortcut page : space.recentlyClosed) retained.add(page.id());
            space.tabStates.keySet().retainAll(retained);
        }
    }

    void reconcileSyncedSessions() {
        for (Space space : activity.store.spaces) {
            SpaceTabs owner = sessions.get(space.id);
            if (owner == null) continue;
            ArrayList<Tab> previous = new ArrayList<>(owner.tabs);
            Tab selected = owner.selected;
            owner.tabs.clear();
            for (Shortcut page : space.pages) {
                Tab tab = previous.stream().filter(item -> item.id.equals(page.id())
                        && item.containerId.equals(page.containerId()) && item.url.equals(page.url()))
                        .findFirst().orElse(null);
                if (tab == null) restoreTab(space, page);
                else {
                    owner.tabs.add(tab);
                    previous.remove(tab);
                }
            }
            for (Tab tab : previous) {
                if (BrowserActivity.BLANK.equals(tab.url) && space.pages.isEmpty()) owner.tabs.add(tab);
                else releaseTab(tab);
            }
            owner.selected = owner.tabs.contains(selected) ? selected
                    : owner.tabs.isEmpty() ? null : owner.tabs.get(Math.min(space.selected, owner.tabs.size() - 1));
        }
        if (activity.privateSpace == null && activity.miniBrowser == null) {
            if (current() == null) restoreSpace();
            else if (activity.screen == Screen.PAGE) activity.tabNavigation.select(current());
        }
    }

    void releaseTab(Tab tab) {
        if (activity.fullscreenSession == tab.session) activity.pageControls.leaveFullscreen();
        if (activity.firstPane.getSession() == tab.session) activity.firstPane.releaseSession();
        if (activity.secondPane.getSession() == tab.session) activity.secondPane.releaseSession();
        if (tab.session.isOpen()) tab.session.close();
    }
}
