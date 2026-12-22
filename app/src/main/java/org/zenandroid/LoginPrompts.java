package org.zenandroid;

import org.mozilla.geckoview.Autocomplete;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

import java.net.URI;
import java.util.Locale;
import java.util.function.Supplier;

/** Gecko storage is runtime-wide. Only offer logins for the visible, non-private HTTPS page. */
final class LoginPrompts implements Autocomplete.StorageDelegate, GeckoSession.PromptDelegate {
    interface SheetFactory { ZenSheet open(String title); }
    private final MozillaSync sync;
    private final Supplier<GeckoSession> active;
    private final Supplier<String> url;
    private final SheetFactory sheets;
    private final java.util.function.Consumer<Boolean> saved;

    LoginPrompts(MozillaSync sync, Supplier<GeckoSession> active, Supplier<String> url,
                 SheetFactory sheets, java.util.function.Consumer<Boolean> saved) {
        this.sync = sync;
        this.active = active;
        this.url = url;
        this.sheets = sheets;
        this.saved = saved;
    }

    static String httpsOrigin(String value) {
        if (value == null) return null;
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                    || uri.getHost() == null || uri.getPort() > 65535) return null;
            int port = uri.getPort();
            return "https://" + uri.getHost().toLowerCase(Locale.ROOT)
                    + (port == -1 || port == 443 ? "" : ":" + port);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static boolean matches(String origin, String loginOrigin, String formAction) {
        return origin != null && origin.equals(httpsOrigin(loginOrigin))
                && (formAction == null || formAction.isEmpty() || origin.equals(httpsOrigin(formAction)));
    }

    private String origin(GeckoSession session) {
        if (session == null || session != active.get() || !sync.getPasswordsEnabled()
                || session.getSettings().getUsePrivateMode()) return null;
        return httpsOrigin(url.get());
    }

    @Override public GeckoResult<Autocomplete.LoginEntry[]> onLoginFetch(String domain) {
        GeckoSession session = active.get();
        String page = origin(session);
        Autocomplete.LoginEntry[] empty = new Autocomplete.LoginEntry[0];
        if (page == null || domain.isEmpty()) return GeckoResult.fromValue(empty);
        String host = URI.create(page).getHost();
        if (!host.equals(domain) && !host.endsWith("." + domain)) return GeckoResult.fromValue(empty);
        GeckoResult<Autocomplete.LoginEntry[]> result = new GeckoResult<>();
        sync.fetchLogins(page, matches -> result.complete(page.equals(origin(session)) ? matches : empty));
        return result;
    }

    @Override public GeckoResult<PromptResponse> onLoginSelect(GeckoSession session,
            AutocompleteRequest<Autocomplete.LoginSelectOption> request) {
        return prompt(session, request, false);
    }

    @Override public GeckoResult<PromptResponse> onLoginSave(GeckoSession session,
            AutocompleteRequest<Autocomplete.LoginSaveOption> request) {
        return prompt(session, request, true);
    }

    private <T extends Autocomplete.Option<Autocomplete.LoginEntry>> GeckoResult<PromptResponse> prompt(
            GeckoSession session, AutocompleteRequest<T> request, boolean save) {
        String page = origin(session);
        if (page == null) return GeckoResult.fromValue(request.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        ZenSheet menu = null;
        for (T choice : request.options) {
            Autocomplete.LoginEntry login = choice.value;
            if (!matches(page, login.origin, login.formActionOrigin) || login.httpRealm != null
                    || login.password == null || login.password.isEmpty()) continue;
            if (!save && (login.guid == null || (choice.hint & Autocomplete.SelectOption.Hint.INSECURE_FORM) != 0)) continue;
            if (menu == null) menu = sheets.open(page);
            String user = login.username == null || login.username.trim().isEmpty() ? "this account" : login.username;
            String label = save ? "Save password for " + user + "?" : "Sign in as " + user;
            menu.row(R.drawable.ic_lock, label, true, () -> {
                if (request.isComplete()) return;
                result.complete(page.equals(origin(session)) ? request.confirm(choice) : request.dismiss());
            });
        }
        if (menu == null) return GeckoResult.fromValue(request.dismiss());
        ZenSheet dialog = menu;
        dialog.row(R.drawable.ic_close, "Not now", true, () -> {});
        dialog.onClose(() -> {
            if (!request.isComplete()) result.complete(request.dismiss());
        });
        request.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt prompt) { dialog.dismiss(); }
            @Override public void onPromptUpdate(BasePrompt prompt) { dialog.dismiss(); }
        });
        dialog.show();
        return result;
    }

    @Override public void onLoginSave(Autocomplete.LoginEntry login) {
        if (matches(origin(active.get()), login.origin, login.formActionOrigin) && login.httpRealm == null)
            sync.saveLogin(login, saved);
    }
}
