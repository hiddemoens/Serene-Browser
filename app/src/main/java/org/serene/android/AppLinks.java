package org.serene.android;

import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

final class AppLinks {
    private final BrowserActivity activity;

    AppLinks(BrowserActivity activity) {
        this.activity = activity;
    }

    SereneDialog appLinkPrompt;

    boolean startExternalApp(Intent intent) {
        // An intent URL can name this browser as its target.
        if (activity.getPackageName().equals(intent.getPackage())) return false;
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    GeckoResult<AllowOrDeny> handleWebAppLink(Tab tab, ExternalAppLink link, boolean redirect) {
        String host = appLinkChoiceHost(tab, link);
        String choice = host == null ? null : activity.prefs.appLinkChoice(activity.currentSpace().id, host);
        if (BrowserPreferences.APP_LINK_BROWSER.equals(choice)) return null;
        boolean offer = link.offerForWebNavigation(tab.url, redirect);
        if (choice == null && !offer) return null;
        ActivityInfo app = link.webApp(activity);
        if (app == null) return null;
        if (appLinkPrompt == null && activity.resumed && app.packageName.equals(choice)
                && tab.userStartedAppLinkNavigation && startExternalApp(link.intent())) {
            return GeckoResult.deny();
        }
        return offer ? askToOpenApp(tab, link, app) : null;
    }

    private String appLinkChoiceHost(Tab tab, ExternalAppLink link) {
        return tab.session.getSettings().getUsePrivateMode() ? null : link.rememberHost();
    }

    GeckoResult<AllowOrDeny> askToOpenApp(Tab tab, ExternalAppLink link, ActivityInfo app) {
        if (appLinkPrompt != null) return GeckoResult.deny();
        GeckoResult<AllowOrDeny> decision = new GeckoResult<>();
        Uri target = link.intent().getData();
        CharSequence appLabel = app == null ? null : app.applicationInfo.loadLabel(activity.getPackageManager());
        SereneDialog dialog = activity.popup(R.drawable.ic_open_in_new,
                appLabel == null ? "Open external app?" : "Open " + appLabel + "?");
        dialog.setMessage(isWebUrl(target.toString()) ? target.getHost() : target.getScheme() + ":");
        String host = appLinkChoiceHost(tab, link);
        String spaceId = activity.currentSpace().id;
        boolean[] remember = {false};
        if (host != null) dialog.addOptionalCheckbox("Remember in this Space", remember);
        if (link.webLink() || link.fallback() != null) {
            dialog.secondaryButton("Continue in Serene", () -> {
                if (remember[0]) activity.prefs.setAppLinkChoice(spaceId, host, BrowserPreferences.APP_LINK_BROWSER);
            });
        } else {
            dialog.cancelButton("Cancel");
        }
        dialog.submitButton("Open app", () -> {
            if (activity.sessionController.activeWebsiteSession() == tab.session && activity.pageActions.linkPreview == null) {
                if (startExternalApp(link.intent())) {
                    if (remember[0]) activity.prefs.setAppLinkChoice(spaceId, host, app.packageName);
                    appLinkPrompt = null;
                    decision.complete(AllowOrDeny.DENY);
                } else {
                    activity.toast("No app can open this link");
                }
            }
            dialog.dismiss();
        });
        dialog.setOnDismissListener(ignored -> {
            if (appLinkPrompt != dialog) return;
            appLinkPrompt = null;
            // Continue the original web request so redirects, form submissions and new tabs retain their context.
            decision.complete(link.webLink() ? AllowOrDeny.ALLOW : AllowOrDeny.DENY);
            if (activity.resumed && link.fallback() != null) showAppLinkFallback(tab.session, link);
        });
        appLinkPrompt = dialog;
        dialog.show();
        return link.webLink() ? decision : GeckoResult.deny();
    }

    void openAppFromMenu(Tab tab, ExternalAppLink link) {
        ActivityInfo app = link.webApp(activity);
        if (app == null) {
            activity.toast("No app can open this link");
            return;
        }
        String host = appLinkChoiceHost(tab, link);
        if (host != null && !app.packageName.equals(activity.prefs.appLinkChoice(activity.currentSpace().id, host))) {
            askToOpenApp(tab, link, app);
        } else if (!startExternalApp(link.intent())) activity.toast("No app can open this link");
    }

    void showAppLinkFallback(GeckoSession session, ExternalAppLink link) {
        if (link.fallback() == null) {
            activity.toast("No app can open this link");
        } else {
            activity.root.post(() -> {
                if (activity.sessionController.activeWebsiteSession() == session) session.loadUri(link.fallback().toString());
            });
        }
    }
}
