package org.zenandroid;

import android.os.CancellationSignal;
import android.view.View;
import androidx.activity.ComponentActivity;

import org.mozilla.geckoview.Autocomplete;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

import java.net.URI;
import java.util.ArrayList;
import java.util.Locale;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Gecko storage is runtime-wide. Only offer form data for the visible, non-private HTTPS page. */
final class LoginPrompts extends WebsitePrompts implements Autocomplete.StorageDelegate {
    interface SheetFactory { ZenSheet open(String title); }
    interface PasswordUnlock { void authenticate(CancellationSignal cancel, Consumer<Boolean> done); }
    private final Function<String, ZenDialog> choices;
    private final Consumer<View> choiceHaptic;
    private final MozillaSync sync;
    private final Supplier<GeckoSession> active;
    private final Supplier<String> url;
    private final SheetFactory sheets;
    private final PasswordUnlock unlock;
    private final PasswordUnlock unlockCard;
    private final BooleanSupplier cardsEnabled;
    private final java.util.function.BiConsumer<String, Boolean> saved;
    private final WeakHashMap<GeckoSession, String> skippedLoginFill = new WeakHashMap<>();

    LoginPrompts(ComponentActivity activity, Function<String, ZenDialog> choices, Consumer<View> choiceHaptic, MozillaSync sync, Supplier<GeckoSession> active, Supplier<String> url,
                 SheetFactory sheets, PasswordUnlock unlock, java.util.function.BiConsumer<String, Boolean> saved,
                 BooleanSupplier allowNewWindows, BooleanSupplier cardsEnabled, PasswordUnlock unlockCard) {
        super(activity, choices, active, allowNewWindows);
        this.choices = choices;
        this.choiceHaptic = choiceHaptic;
        this.sync = sync;
        this.active = active;
        this.url = url;
        this.sheets = sheets;
        this.unlock = unlock;
        this.saved = saved;
        this.cardsEnabled = cardsEnabled;
        this.unlockCard = unlockCard;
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

    @Override public GeckoResult<PromptResponse> onChoicePrompt(GeckoSession session, ChoicePrompt prompt) {
        if (session != active.get()) {
            return GeckoResult.fromValue(prompt.dismiss());
        }

        ArrayList<ChoicePrompt.Choice> rows = new ArrayList<>();
        addChoices(rows, prompt.choices);
        String[] labels = new String[rows.size()];
        int selected = -1;
        for (int i = 0; i < rows.size(); i++) {
            ChoicePrompt.Choice row = rows.get(i);
            labels[i] = row.label;
            if (row.selected) selected = i;
        }
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        ZenDialog dialog = choices.apply(prompt.title);
        if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
            boolean[] checked = new boolean[rows.size()];
            for (int i = 0; i < checked.length; i++) checked[i] = rows.get(i).selected;
            dialog.setMultiChoiceItems(labels, checked, position -> selectable(rows.get(position)));
            dialog.cancelButton("Cancel").submitButton("Select", () -> {
                if (prompt.isComplete()) return;
                ArrayList<ChoicePrompt.Choice> selectedRows = new ArrayList<>();
                for (int i = 0; i < checked.length; i++) {
                    if (checked[i] && rows.get(i).items == null) selectedRows.add(rows.get(i));
                }
                choiceHaptic.accept(dialog.getWindow().getDecorView());
                result.complete(prompt.confirm(selectedRows.toArray(new ChoicePrompt.Choice[0])));
                dialog.dismiss();
            });
        } else {
            dialog.setWebsiteChoiceItems(labels, selected, position -> selectable(rows.get(position)), view -> {
                if (!prompt.isComplete()) choiceHaptic.accept(view);
            }, (window, position) -> {
                if (!prompt.isComplete()) result.complete(prompt.confirm(rows.get(position)));
            });
        }
        View dialogView = dialog.getWindow().getDecorView();
        dialog.setOnCancelListener(window -> {
            if (!prompt.isComplete()) choiceHaptic.accept(dialogView);
        });
        dialog.onClose(() -> {
            if (!prompt.isComplete()) result.complete(prompt.dismiss());
        });
        prompt.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt dismissed) { dialog.dismiss(); }
            @Override public void onPromptUpdate(BasePrompt updated) { dialog.dismiss(); }
        });
        dialog.show();
        return result;
    }

    private static boolean selectable(ChoicePrompt.Choice choice) {
        return !choice.disabled && !choice.separator && choice.items == null;
    }

    private static void addChoices(ArrayList<ChoicePrompt.Choice> rows, ChoicePrompt.Choice[] choices) {
        for (ChoicePrompt.Choice choice : choices) {
            rows.add(choice);
            if (choice.items != null) addChoices(rows, choice.items);
        }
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

    private String cardPage(GeckoSession session) {
        if (session == null || session != active.get() || !cardsEnabled.getAsBoolean()
                || session.getSettings().getUsePrivateMode()) return null;
        String page = url.get();
        return httpsOrigin(page) == null ? null : page;
    }

    @Override public GeckoResult<Autocomplete.CreditCard[]> onCreditCardFetch() {
        GeckoSession session = active.get();
        String page = cardPage(session);
        Autocomplete.CreditCard[] empty = new Autocomplete.CreditCard[0];
        if (page == null) return GeckoResult.fromValue(empty);
        GeckoResult<Autocomplete.CreditCard[]> result = new GeckoResult<>();
        sync.cardCandidates(cards -> result.complete(page.equals(cardPage(session)) ? cards : empty));
        return result;
    }

    @Override public GeckoResult<PromptResponse> onCreditCardSelect(GeckoSession session,
            AutocompleteRequest<Autocomplete.CreditCardSelectOption> request) {
        return cardPrompt(session, request, false);
    }

    @Override public GeckoResult<PromptResponse> onCreditCardSave(GeckoSession session,
            AutocompleteRequest<Autocomplete.CreditCardSaveOption> request) {
        return cardPrompt(session, request, true);
    }

    private <T extends Autocomplete.Option<Autocomplete.CreditCard>> GeckoResult<PromptResponse> cardPrompt(
            GeckoSession session, AutocompleteRequest<T> request, boolean save) {
        String page = cardPage(session);
        if (page == null) return GeckoResult.fromValue(request.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        CancellationSignal auth = new CancellationSignal();
        boolean[] selected = {false};
        ZenSheet sheet = null;
        for (T option : request.options) {
            Autocomplete.CreditCard card = option.value;
            if (card.number == null || card.number.length() < 4 || (!save && (card.guid == null || card.guid.isEmpty()))
                    || (!save && (option.hint & Autocomplete.SelectOption.Hint.INSECURE_FORM) != 0)) continue;
            if (sheet == null) sheet = sheets.open(httpsOrigin(page));
            String suffix = card.number.substring(card.number.length() - 4);
            sheet.row(R.drawable.ic_lock, (save ? "Save card ending in " : "Fill card ending in ") + suffix, true, () -> {
                if (selected[0] || request.isComplete()) return;
                selected[0] = true;
                unlockCard.authenticate(auth, verified -> {
                    if (auth.isCanceled() || request.isComplete()) return;
                    if (!verified || !page.equals(cardPage(session))) {
                        result.complete(request.dismiss());
                        return;
                    }
                    if (save) {
                        sync.saveCard(card, ok -> saved.accept("Card", ok));
                        result.complete(request.confirm(option));
                        return;
                    }
                    sync.resolveCard(card.guid, current -> {
                        if (auth.isCanceled() || request.isComplete()) return;
                        result.complete(current != null && page.equals(cardPage(session))
                                ? request.confirm(new Autocomplete.CreditCardSelectOption(current)) : request.dismiss());
                    });
                });
            });
        }
        if (sheet == null) return GeckoResult.fromValue(request.dismiss());
        ZenSheet dialog = sheet;
        dialog.onClose(() -> {
            if (!selected[0] && !request.isComplete()) result.complete(request.dismiss());
        });
        request.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt prompt) { close(); }
            @Override public void onPromptUpdate(BasePrompt prompt) { close(); }

            private void close() {
                auth.cancel();
                if (!request.isComplete()) result.complete(request.dismiss());
                dialog.dismiss();
            }
        });
        dialog.show();
        return result;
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
