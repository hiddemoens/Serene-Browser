package org.serene.android;

import android.graphics.PointF;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.TranslationsController.SessionTranslation;
import org.serene.android.WorkspaceStore.Shortcut;
import java.util.List;
import java.util.UUID;

final class Tab {
    SessionTranslation.TranslationState translation;
    int documentGeneration;
    final GeckoSession session;
    final String containerId;
    String id = UUID.randomUUID().toString();
    String url;
    String title = "";
    boolean desktop;
    Boolean desktopOverride;
    int scrollY;
    boolean hasPainted;
    boolean loadSucceeded;
    boolean loading;
    int loadProgress = 100;
    // Keep the last painted color behind the system bars during navigation.
    Integer siteColor;
    boolean canGoBack;
    boolean canGoForward;
    PointF downloadOrigin;
    boolean userStartedAppLinkNavigation;
    TabOpener opener;
    GeckoSession.SessionState sessionState;
    WebsiteApp installableApp;
    WebsiteApp launchedApp;

    boolean standalone() {
        return launchedApp != null && launchedApp.contains(url);
    }

    void reloadIfOpen() {
        if (session.isOpen()) session.reload();
    }

    Tab(GeckoSession session, String containerId, String url) {
        this.session = session;
        this.containerId = containerId;
        this.url = url;
    }

    boolean hasTile(List<Shortcut> tiles) {
        return tiles.stream().anyMatch(tile -> tile.id().equals(id) && tile.containerId().equals(containerId));
    }
}
