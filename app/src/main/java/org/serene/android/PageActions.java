package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;

import org.serene.android.BrowserActivity.Screen;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.TranslationsController.Language;
import org.mozilla.geckoview.TranslationsController.RuntimeTranslation;
import org.mozilla.geckoview.TranslationsController.SessionTranslation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

final class PageActions {
    private final BrowserActivity activity;

    PageActions(BrowserActivity activity) {
        this.activity = activity;
    }

    Jelly.Row findBar;
    private Jelly.Row closingFinder;
    private GeckoSession findSession;
    PageContextMenu pageContextMenu;
    LinkPreview linkPreview;

    void openFinder(GeckoSession session) {
        closeFinder();
        if (closingFinder != null) activity.content.removeView(closingFinder);
        findSession = session;
        var finder = session.getFinder();
        finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL);
        findBar = new Jelly.Row(activity, 2, activity.ui.dp(4));
        findBar.setPaddingRelative(activity.ui.dp(14), 0, activity.ui.dp(4), 0);
        findBar.setBackground(activity.backdrop());
        findBar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            }
        });
        findBar.setClipToOutline(true);
        findBar.setElevation(activity.ui.dp(10));
        EditText query = new EditText(activity);
        query.setHint("Find in page");
        query.setSingleLine();
        query.setSaveEnabled(false);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setTextColor(activity.ui.resolve(TEXT));
        query.setHintTextColor(activity.ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
        query.setPadding(0, 0, 0, 0);
        TextView result = activity.ui.text("", 13, MUTED);
        Consumer<Boolean> search = backwards -> {
            String term = query.getText().toString();
            if (term.isEmpty()) {
                result.setText("");
                finder.clear();
                return;
            }
            finder.find(term, backwards ? GeckoSession.FINDER_FIND_BACKWARDS : GeckoSession.FINDER_FIND_FORWARD)
                    .accept(match -> activity.runOnUiThread(() -> {
                        if (match != null && findSession == session && query.getText().toString().equals(term))
                            result.setText(match.current + "/" + match.total);
                    }), failure -> activity.runOnUiThread(() -> result.setText("")));
        };
        query.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence t, int s, int c, int a) {}
            public void onTextChanged(CharSequence t, int s, int b, int c) {}
            public void afterTextChanged(android.text.Editable t) { search.accept(false); }
        });
        query.setOnEditorActionListener((view, action, event) -> {
            search.accept(false);
            return true;
        });
        findBar.addView(query, new LinearLayout.LayoutParams(0, -1, 1));
        findBar.addView(result);
        findBar.addView(activity.ui.icon(R.drawable.ic_back, TEXT, "Previous match", () -> search.accept(true)), activity.square(44));
        findBar.addView(activity.ui.icon(R.drawable.ic_next, TEXT, "Next match", () -> search.accept(false)), activity.square(44));
        findBar.addView(activity.ui.icon(R.drawable.ic_close, TEXT, "Close find", this::closeFinder), activity.square(44));
        activity.toolbar.setVisibility(activity.toolbar.getParent() == activity.sidebarAddress ? View.INVISIBLE : View.GONE);
        activity.content.addView(findBar, new FrameLayout.LayoutParams(activity.ui.dp(344), activity.ui.dp(44), Gravity.TOP | Gravity.LEFT));
        layoutFindBar();
        if (activity.toolbar.getParent() == activity.content) findBar.morphFrom(activity.toolbar);
        findBar.split(true, null);
        query.requestFocus();
        query.post(() -> activity.getSystemService(InputMethodManager.class).showSoftInput(query, 0));
    }

    void layoutFindBar() {
        var bar = findBar != null ? findBar : closingFinder;
        if (bar == null || activity.content.getWidth() == 0) return;
        int inset = activity.ui.dp(10);
        int width = Math.min(activity.ui.dp(344), Math.max(0, activity.content.getWidth() - 2 * inset));
        var params = bar.getLayoutParams();
        if (params.width != width) {
            params.width = width;
            bar.setLayoutParams(params);
        }
        int paneCenter = activity.panes.getLeft() + (activity.browser.getLeft() + activity.browser.getRight()) / 2;
        int paneBottom = activity.panes.getTop() + activity.browser.getBottom();
        int right = Math.max(inset, activity.content.getWidth() - width - inset);
        boolean narrowSplitPane = activity.browser.getWidth() < activity.panes.getWidth()
                && activity.browser.getWidth() < width + 2 * inset;
        int left = narrowSplitPane
                ? (paneCenter < activity.content.getWidth() / 2f ? inset : right)
                : Math.max(inset, Math.min(paneCenter - width / 2, right));
        bar.setTranslationX(left);
        boolean atTop = activity.toolbar.getParent() == activity.content && activity.prefs.choice("toolbar") == 1;
        bar.setTranslationY(atTop ? inset : Math.max(inset, paneBottom - params.height - inset));
    }

    void closeFinder() {
        if (findBar == null) return;
        if (findSession.isOpen()) findSession.getFinder().clear();
        var closing = findBar;
        closing.clearFocus();
        closing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        for (int i = 0; i < closing.getChildCount(); i++) closing.getChildAt(i).setEnabled(false);
        closingFinder = closing;
        findBar = null;
        closing.split(false, () -> {
            activity.content.removeView(closing);
            if (closingFinder == closing) closingFinder = null;
        });
        findSession = null;
        activity.toolbar.setVisibility(activity.pageControls.barHidden ? View.INVISIBLE : View.VISIBLE);
        activity.hideKeyboard();
    }

    void showLinkPreview(Tab source, String url) {
        activity.dismissSheet();
        activity.hideKeyboard();
        Tab tab = activity.sessionController.createTab(activity.currentSpace(), url, source.containerId);
        tab.session.open(BrowserActivity.runtime);
        presentLinkPreview(source, tab, url);
        tab.session.loadUri(url);
    }

    void presentLinkPreview(Tab source, Tab tab, String url) {
        LinkPreview preview = new LinkPreview(activity, activity.ui, source, tab.session, url, () -> {
            activity.sessionController.tabs().tabs.add(tab);
            activity.tabNavigation.select(tab);
            if (tab.loadSucceeded && isWebUrl(tab.url)) activity.sessionController.rememberVisit(tab);
        }, activity.privateSpace == null && !activity.sessionController.isMiniTab(source) && activity.splitController.canSplit(source) ? () -> {
            activity.sessionController.tabs().tabs.add(tab);
            activity.splitController.createSplit(source, tab, activity.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE ? "vsep" : "hsep");
            if (tab.loadSucceeded && isWebUrl(tab.url)) activity.sessionController.rememberVisit(tab);
        } : null);
        if (activity.currentSpace().locked)
            preview.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        linkPreview = preview;
        preview.setOnDismissListener(dialog -> {
            if (linkPreview == preview) linkPreview = null;
        });
        preview.show();
    }

    // Sync and layout refreshes can reattach the same page while Glance is open.
    void dismissPreviewUnlessSource(Tab tab) {
        if (linkPreview != null && !linkPreview.belongsTo(tab)) dismissLinkPreview();
    }

    void dismissLinkPreview() {
        if (linkPreview == null) return;
        linkPreview.dismiss();
        linkPreview = null;
    }

    void showPageContextMenu(Tab tab, int x, int y, GeckoSession.ContentDelegate.ContextElement element) {
        List<PageContextMenu.Item> actions = new ArrayList<>();
        boolean privateMode = tab.session.getSettings().getUsePrivateMode();
        String link = element.linkUri;
        boolean webLink = link != null && isWebUrl(link);
        if (webLink) {
            ExternalAppLink appLink = ExternalAppLink.parse(link);
            if (appLink != null && appLink.webApp(activity) != null) {
                actions.add(new PageContextMenu.Item(R.drawable.ic_open_in_new, "Open in app",
                        () -> activity.appLinks.openAppFromMenu(tab, appLink)));
            }
            if (!privateMode) {
                actions.add(new PageContextMenu.Item(R.drawable.ic_eye, "Preview link", () -> showLinkPreview(tab, link)));
            }
            actions.add(new PageContextMenu.Item(R.drawable.ic_plus, "Open in new tab", () -> activity.tabNavigation.openWebLink(tab, link)));
            if (!privateMode) {
                actions.add(new PageContextMenu.Item(R.drawable.ic_container, "Open in Container",
                        () -> activity.spaceEditor.chooseContainerId("Open link in Container", id -> activity.tabNavigation.openTab(link, id))));
            }
            actions.add(new PageContextMenu.Item(R.drawable.ic_copy, "Copy link", () -> {
                ClipData clip = ClipData.newPlainText("Link", link);
                if (privateMode) {
                    android.os.PersistableBundle extras = new android.os.PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                }
                activity.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                if (Build.VERSION.SDK_INT < 33) activity.toast("Link copied");
            }));
            actions.add(new PageContextMenu.Item(R.drawable.ic_share, "Share link", () -> shareLink(link, "Share link")));
        }
        String image = element.srcUri;
        if (element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE && image != null
                && WebsiteDownloads.canSaveImage(image)) {
            actions.add(new PageContextMenu.Item(R.drawable.ic_down, "Save image",
                    () -> activity.websiteDownloads.saveImage(BrowserActivity.runtime, image, privateMode ? tab.containerId : null)));
        }
        if (actions.isEmpty()) return;
        activity.dismissSheet();
        PageContextMenu menu = new PageContextMenu(activity.content, activity.ui, activity.accent(),
                webLink ? Uri.parse(link).getHost() : null, actions, this::dismissPageContextMenu);
        if (menu.open(activity.ui, x, y)) {
            pageContextMenu = menu;
            activity.ui.haptics.play(menu);
        }
    }

    void shareLink(String link, String title) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link);
        activity.startActivity(Intent.createChooser(share, title));
    }

    void dismissPageContextMenu() {
        if (pageContextMenu == null) return;
        pageContextMenu.close();
        pageContextMenu = null;
    }

    void showSitePermissions(SereneSheet menu, Tab tab) {
        View origin = menu.currentPage();
        String url = tab.url;
        var storage = BrowserActivity.runtime.getStorageController();
        storage.getPermissions(url, tab.containerId, tab.session.getSettings().getUsePrivateMode()).accept(permissions -> {
            if (!menu.isShowing() || menu.currentPage() != origin
                    || activity.sessionController.activeWebsiteSession() != tab.session || !url.equals(tab.url)) return;
            menu.openSubmenu("Site permissions", () -> {
                boolean hasPermissions = false;
                if (permissions != null) {
                    for (var permission : permissions) {
                        String label = WebsitePermissions.label(permission);
                        if (label == null) continue;
                        hasPermissions = true;
                        String value = switch (permission.value) {
                            case GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW -> "Allowed";
                            case GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY -> "Blocked";
                            default -> "Ask";
                        };
                        menu.rowKeepingOpen(R.drawable.ic_lock, label + "\n" + value, true,
                                () -> menu.openSubmenu(label, () -> {
                                    addPermissionChoice(menu, tab, url, permission, "Ask",
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT);
                                    addPermissionChoice(menu, tab, url, permission, "Allow",
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW);
                                    addPermissionChoice(menu, tab, url, permission, "Block",
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY);
                                }));
                    }
                }
                if (!hasPermissions) menu.message("No saved permissions for this site.");
            });
        }, ignored -> {
            if (menu.isShowing() && menu.currentPage() == origin) {
                menu.openSubmenu("Site permissions", () -> menu.message("Could not read site permissions."));
            }
        });
    }

    private void addPermissionChoice(SereneSheet menu, Tab tab, String url,
                                     GeckoSession.PermissionDelegate.ContentPermission permission,
                                     String label, int value) {
        var row = menu.row(R.drawable.ic_lock, label, true, () -> {
            if (activity.sessionController.activeWebsiteSession() == tab.session && url.equals(tab.url)) {
                BrowserActivity.runtime.getStorageController().setPermission(permission, value);
            }
        });
        row.setSelected(permission.value == value);
        if (row.isSelected()) {
            row.setContentDescription(label + ", current");
            row.addView(activity.ui.icon(R.drawable.ic_check, activity.accent(), null, null), activity.square(32));
        }
    }

    void showPageMenu() {
        activity.hideKeyboard();
        activity.tabMenu.showTabSheet(activity.sessionController.current(), true);
    }

    private boolean showingPage(Tab tab, String url) {
        return activity.foreground && activity.screen == Screen.PAGE && activity.sessionController.current() == tab && tab.url.equals(url)
                && tab.session.isOpen() && !activity.spaceAccess.spaceLocks.requiresUnlock(activity.currentSpace());
    }

    void openReader(Tab tab) {
        String url = tab.url;
        int generation = tab.documentGeneration;
        if (!showingPage(tab, url)) return;
        var extractor = tab.session.getSessionPageExtractor();
        extractor.getPageMetadata().accept(metadata -> {
            if (!showingDocument(tab, url, generation)) return;
            if (metadata == null || !metadata.isReaderable || metadata.isGated) {
                activity.toast("Reader View is not available for this page");
                return;
            }
            extractor.getPageContent(new org.mozilla.geckoview.PageExtractionController.ContentParams(true, true))
                    .accept(text -> {
                        if (!showingDocument(tab, url, generation)) return;
                        if (text == null || text.isBlank()) {
                            activity.toast("Reader View could not find article text");
                            return;
                        }
                        if (activity.readerView != null) activity.readerView.dismiss();
                        activity.readerView = new ReaderView(activity, activity.ui, activity.prefs, activity.tabTitle(tab), text.strip(),
                                activity.privateSpace != null || activity.currentSpace().locked);
                        activity.readerView.setOnDismissListener(dialog -> {
                            if (activity.readerView == dialog) activity.readerView = null;
                        });
                        activity.readerView.show();
                    }, failure -> readerFailure(tab, url, failure));
        }, failure -> readerFailure(tab, url, failure));
    }

    private void readerFailure(Tab tab, String url, Throwable failure) {
        android.util.Log.w("SereneBrowser", "Reader extraction failed", failure);
        if (showingPage(tab, url)) activity.toast("Could not open Reader View");
    }

    private boolean showingDocument(Tab tab, String url, int generation) {
        return showingPage(tab, url) && tab.documentGeneration == generation;
    }

    void translatePage(SereneSheet menu, Tab tab) {
        View origin = menu.currentPage();
        String url = tab.url;
        int generation = tab.documentGeneration;
        var state = tab.translation;
        var detected = state == null ? null : state.detectedLanguages;
        RuntimeTranslation.listSupportedLanguages().accept(support -> {
            if (!menu.isShowing() || menu.currentPage() != origin || !showingDocument(tab, url, generation)) return;
            if (support == null || support.fromLanguages == null || support.toLanguages == null) {
                menu.openSubmenu("Translate page", () -> menu.message("Page translation is not available on this device."));
                return;
            }
            Language source = detected == null ? null : support.fromLanguages.stream()
                    .filter(lang -> lang.code.equalsIgnoreCase(detected.docLangTag)).findFirst().orElse(null);
            Consumer<Language> selectTarget = from -> {
                if (!showingDocument(tab, url, generation)) return;
                var targets = new ArrayList<>(support.toLanguages);
                targets.removeIf(lang -> lang.code.equals(from.code));
                String preferred = detected != null && detected.userLangTag != null ? detected.userLangTag
                        : Locale.getDefault().getLanguage();
                targets.sort(java.util.Comparator.comparing((Language lang) -> !lang.code.equalsIgnoreCase(preferred))
                        .thenComparing(lang -> lang.localizedDisplayName));
                chooseTranslationLanguage(menu, "Translate page to", targets, false, to -> {
                    if (!showingDocument(tab, url, generation)) return;
                    activity.toast("Translating… Language models may need to download.");
                    tab.session.getSessionTranslation().translate(from.code, to.code,
                            new SessionTranslation.TranslationOptions.Builder().downloadModel(true).build())
                            .accept(ignored -> {}, failure -> translationFailure(tab, url, generation, failure));
                });
            };
            if (source != null) selectTarget.accept(source);
            else chooseTranslationLanguage(menu, "Translate page from", support.fromLanguages.stream().sorted().toList(),
                    true, selectTarget);
        }, failure -> translationFailure(tab, url, generation, failure));
    }

    private void chooseTranslationLanguage(SereneSheet menu, String title, List<Language> languages,
                                           boolean hasNextStep, Consumer<Language> select) {
        menu.openSubmenu(title, () -> {
            if (languages.isEmpty()) menu.message("No supported translation languages.");
            for (Language language : languages) {
                if (hasNextStep) {
                    menu.rowKeepingOpen(R.drawable.ic_globe, language.localizedDisplayName, true,
                            () -> select.accept(language));
                } else menu.row(R.drawable.ic_globe, language.localizedDisplayName, true,
                        () -> select.accept(language));
            }
        });
    }

    void translationFailure(Tab tab, String url, int generation, Throwable failure) {
        android.util.Log.w("SereneBrowser", "Page translation failed", failure);
        if (showingDocument(tab, url, generation)) activity.toast("Could not translate or restore this page");
    }
}
