package org.zenandroid;

import android.os.CancellationSignal;

import org.mozilla.geckoview.Autocomplete;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

import java.net.URI;
import java.util.Locale;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Gecko storage is runtime-wide. Only offer form data for the visible, non-private HTTPS page. */
final class LoginPrompts implements Autocomplete.StorageDelegate, GeckoSession.PromptDelegate {
    interface SheetFactory { ZenSheet open(String title); }
    interface PasswordUnlock { void authenticate(CancellationSignal cancel, Consumer<Boolean> done); }
    private final MozillaSync sync;
    private final Supplier<GeckoSession> active;
    private final Supplier<String> url;
    private final SheetFactory sheets;
    private final PasswordUnlock unlock;
    private final java.util.function.BiConsumer<String, Boolean> saved;
    private final WeakHashMap<GeckoSession, String> skippedLoginFill = new WeakHashMap<>();

    LoginPrompts(MozillaSync sync, Supplier<GeckoSession> active, Supplier<String> url,
                 SheetFactory sheets, PasswordUnlock unlock, java.util.function.BiConsumer<String, Boolean> saved) {
        this.sync = sync;
        this.active = active;
        this.url = url;
        this.sheets = sheets;
        this.unlock = unlock;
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

    private String origin(GeckoSession session, boolean address) {
        if (session == null || session != active.get() || !(address ? sync.getAddressesEnabled() : sync.getPasswordsEnabled())
                || session.getSettings().getUsePrivateMode()) return null;
        return httpsOrigin(url.get());
    }

    @Override public GeckoResult<Autocomplete.LoginEntry[]> onLoginFetch(String domain) {
        GeckoSession session = active.get();
        String page = origin(session, false);
        Autocomplete.LoginEntry[] empty = new Autocomplete.LoginEntry[0];
        if (page == null || domain == null || domain.isEmpty()) return GeckoResult.fromValue(empty);
        String host = URI.create(page).getHost();
        if (!host.equals(domain) && !host.endsWith("." + domain)) return GeckoResult.fromValue(empty);
        GeckoResult<Autocomplete.LoginEntry[]> result = new GeckoResult<>();
        sync.fetchLogins(page, matches -> result.complete(page.equals(origin(session, false)) ? matches : empty));
        return result;
    }

    @Override public GeckoResult<PromptResponse> onLoginSelect(GeckoSession session,
            AutocompleteRequest<Autocomplete.LoginSelectOption> request) {
        return prompt(session, request, false, false);
    }

    void onPageStart(GeckoSession session) {
        skippedLoginFill.remove(session);
    }

    @Override public GeckoResult<PromptResponse> onLoginSave(GeckoSession session,
            AutocompleteRequest<Autocomplete.LoginSaveOption> request) {
        return prompt(session, request, true, false);
    }

    @Override public GeckoResult<Autocomplete.Address[]> onAddressFetch() {
        GeckoSession session = active.get();
        String page = origin(session, true);
        Autocomplete.Address[] empty = new Autocomplete.Address[0];
        if (page == null) return GeckoResult.fromValue(empty);
        GeckoResult<Autocomplete.Address[]> result = new GeckoResult<>();
        sync.fetchAddresses(entries -> result.complete(page.equals(origin(session, true)) ? entries : empty));
        return result;
    }

    @Override public GeckoResult<PromptResponse> onAddressSelect(GeckoSession session,
            AutocompleteRequest<Autocomplete.AddressSelectOption> request) {
        return prompt(session, request, false, true);
    }

    @Override public GeckoResult<PromptResponse> onAddressSave(GeckoSession session,
            AutocompleteRequest<Autocomplete.AddressSaveOption> request) {
        return prompt(session, request, true, true);
    }

    private <T extends Autocomplete.Option<?>> GeckoResult<PromptResponse> prompt(
            GeckoSession session, AutocompleteRequest<T> request, boolean save, boolean address) {
        String page = origin(session, address);
        if (page == null) return GeckoResult.fromValue(request.dismiss());
        String loginPage = !save && !address ? url.get() : null;
        if (loginPage != null && loginPage.equals(skippedLoginFill.get(session))) {
            return GeckoResult.fromValue(request.dismiss());
        }
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        CancellationSignal[] pendingUnlock = {null};
        ZenSheet menu = null;
        for (T choice : request.options) {
            if (!save && (choice.hint & Autocomplete.SelectOption.Hint.INSECURE_FORM) != 0) continue;
            String label;
            if (choice.value instanceof Autocomplete.LoginEntry login) {
                if (!matches(page, login.origin, login.formActionOrigin) || login.httpRealm != null
                        || login.password == null || login.password.isEmpty() || (!save && login.guid == null)) continue;
                String user = login.username == null || login.username.trim().isEmpty() ? "this account" : login.username;
                label = save ? "Save password for " + user + "?" : "Sign in as " + user;
            } else if (choice.value instanceof Autocomplete.Address entry) {
                if ((!save && entry.guid == null) || entry.streetAddress == null || entry.streetAddress.isEmpty()) continue;
                label = (save ? "Save address" : "Fill address") + "\n" + entry.name + "\n" + entry.streetAddress
                        + "\n" + entry.postalCode + " " + entry.addressLevel2 + " " + entry.country
                        + (entry.email == null || entry.email.isEmpty() ? "" : "\n" + entry.email)
                        + (entry.tel == null || entry.tel.isEmpty() ? "" : "\n" + entry.tel);
            } else continue;
            if (menu == null) menu = sheets.open(page);
            menu.row(R.drawable.ic_lock, label, true, () -> {
                if (request.isComplete()) return;
                if (!page.equals(origin(session, address))) {
                    result.complete(request.dismiss());
                    return;
                }
                if (choice instanceof Autocomplete.LoginSelectOption selection) {
                    if (pendingUnlock[0] != null) return;
                    CancellationSignal cancel = new CancellationSignal();
                    pendingUnlock[0] = cancel;
                    unlock.authenticate(cancel, verified -> {
                        if (request.isComplete() || cancel.isCanceled()) return;
                        if (!verified || !loginPage.equals(url.get()) || !page.equals(origin(session, false))) {
                            if (!verified && session == active.get() && loginPage.equals(url.get())) {
                                skippedLoginFill.put(session, loginPage);
                            }
                            result.complete(request.dismiss());
                            return;
                        }
                        // Gecko can reuse suggestions fetched before the latest sync.
                        sync.resolveLoginForFill(page, selection.value, current -> {
                            if (request.isComplete() || cancel.isCanceled()) return;
                            if (current != null && loginPage.equals(url.get()) && page.equals(origin(session, false))) {
                                result.complete(request.confirm(new Autocomplete.LoginSelectOption(current, selection.hint)));
                            } else {
                                result.complete(request.dismiss());
                            }
                        });
                    });
                    return;
                }
                // Storage callbacks are runtime-wide and carry no session. Save only
                // the choice the user confirmed on this still-visible HTTPS page.
                if (save && choice.value instanceof Autocomplete.Address entry)
                    sync.saveAddress(entry, ok -> saved.accept("Address", ok));
                if (save && choice.value instanceof Autocomplete.LoginEntry login)
                    sync.saveLogin(login, ok -> saved.accept("Password", ok));
                result.complete(request.confirm(choice));
            });
        }
        if (menu == null) return GeckoResult.fromValue(request.dismiss());
        ZenSheet dialog = menu;
        dialog.row(R.drawable.ic_close, "Not now", true, () -> {
            if (loginPage != null && session == active.get() && loginPage.equals(url.get())) {
                skippedLoginFill.put(session, loginPage);
            }
        });
        dialog.onClose(() -> {
            if (pendingUnlock[0] == null && !request.isComplete()) result.complete(request.dismiss());
        });
        request.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt prompt) { close(); }
            @Override public void onPromptUpdate(BasePrompt prompt) { close(); }

            private void close() {
                if (pendingUnlock[0] != null) {
                    pendingUnlock[0].cancel();
                    if (!request.isComplete()) result.complete(request.dismiss());
                }
                dialog.dismiss();
            }
        });
        dialog.show();
        return result;
    }

    @Override public void onLoginUsed(Autocomplete.LoginEntry login, int fields) {
        String page = origin(active.get(), false);
        if (login.guid != null && matches(page, login.origin, login.formActionOrigin))
            sync.loginUsed(login.guid, page);
    }
}
