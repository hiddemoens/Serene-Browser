package org.serene.android;

import static org.serene.android.SereneChrome.*;

import org.serene.android.BrowserActivity.Screen;

import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

final class PasswordScreen {
    private final BrowserActivity activity;

    PasswordScreen(BrowserActivity activity) {
        this.activity = activity;
    }

    private Consumer<Boolean> pendingPasswordUnlock;
    private int passwordRevealGeneration;

    void completeUnlock(boolean unlocked) {
        Consumer<Boolean> complete = pendingPasswordUnlock;
        pendingPasswordUnlock = null;
        if (complete != null) activity.root.post(() -> complete.accept(unlocked));
    }

    void cancelReveal() {
        passwordRevealGeneration++;
    }

    void openSavedPasswords() {
        activity.libraryScreen.libraryBack = activity.screen;
        activity.hideKeyboard();
        activity.show(Screen.PASSWORDS);
    }

    void renderSavedPasswords() {
        LinearLayout body = activity.browserSettings.settingsPage("Saved passwords", activity.libraryScreen.libraryBack);
        if (!activity.sync.getPasswordsEnabled()) {
            body.addView(activity.browserSettings.settingRow(R.drawable.ic_sync, "Set up password sync", null, () -> activity.show(Screen.SYNC)));
            return;
        }
        body.addView(activity.browserSettings.section("Loading saved passwords…"));
        activity.sync.listSavedLogins(entries -> {
            if (activity.isFinishing() || !body.isAttachedToWindow()) return;
            body.removeAllViews();
            addPasswordAction(body);
            if (entries == null) {
                body.addView(activity.browserSettings.settingRow(R.drawable.ic_refresh, "Could not load saved passwords",
                        "Try again", () -> activity.show(Screen.PASSWORDS)));
            } else if (entries.isEmpty()) {
                body.addView(activity.browserSettings.section("No saved passwords yet"));
            } else {
                addSavedPasswordSearch(body, entries);
            }
        });
    }

    private void addSavedPasswordSearch(LinearLayout body, List<MozillaSync.SavedLogin> entries) {
        LinearLayout search = activity.ui.row();
        search.setBackground(activity.ui.pillSurface(TILE));
        search.addView(activity.ui.icon(R.drawable.ic_search, MUTED, null, null),
                new LinearLayout.LayoutParams(activity.ui.dp(42), activity.ui.dp(48)));
        EditText query = new EditText(activity);
        query.setHint("Search sites or usernames");
        query.setSingleLine();
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (Build.VERSION.SDK_INT >= 29) query.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        query.setSaveEnabled(false);
        query.setTextColor(activity.ui.resolve(TEXT));
        query.setHintTextColor(activity.ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
        query.setPaddingRelative(0, 0, activity.ui.dp(12), 0);
        search.addView(query, new LinearLayout.LayoutParams(0, activity.ui.dp(48), 1));
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2);
        row.setMargins(activity.ui.dp(16), 0, activity.ui.dp(16), activity.ui.dp(8));
        activity.chromePage.addView(search, activity.chromePage.getChildCount() - 1, row);
        query.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            activity.hideKeyboard();
            return true;
        });
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                String term = value.toString().trim().toLowerCase(Locale.ROOT);
                List<MozillaSync.SavedLogin> matches = term.isEmpty() ? entries : entries.stream()
                        .filter(entry -> entry.getOrigin().toLowerCase(Locale.ROOT).contains(term)
                                || entry.getUsername().toLowerCase(Locale.ROOT).contains(term))
                        .collect(java.util.stream.Collectors.toList());
                body.removeAllViews();
                ((ScrollView) body.getParent()).scrollTo(0, 0);
                addPasswordAction(body);
                if (matches.isEmpty()) body.addView(activity.browserSettings.section("No matching passwords"));
                else appendSavedPasswords(body, matches, 0);
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        appendSavedPasswords(body, entries, 0);
    }

    private void addPasswordAction(LinearLayout body) {
        body.addView(activity.browserSettings.settingRow(R.drawable.ic_plus, "Add password", null, () -> {
            activity.hideKeyboard();
            editSavedPassword(body, null, null);
        }));
    }

    private void appendSavedPasswords(LinearLayout body, List<MozillaSync.SavedLogin> entries, int offset) {
        int end = Math.min(offset + 40, entries.size());
        for (var entry : entries.subList(offset, end)) {
            String username = entry.getUsername().isEmpty() ? "No username" : entry.getUsername();
            String detail = entry.getRealm() == null ? username : username + " · " + entry.getRealm();
            body.addView(activity.browserSettings.settingRow(R.drawable.ic_lock, entry.getOrigin(), detail,
                    () -> unlockSavedPassword(body, entry), activity.ui.icon(R.drawable.ic_eye, MUTED, null, null)));
        }
        if (end < entries.size()) body.addView(activity.browserSettings.settingRow(R.drawable.ic_next, "Show more", null, () -> {
            body.removeViewAt(body.getChildCount() - 1);
            appendSavedPasswords(body, entries, end);
        }));
    }

    private void unlockSavedPassword(LinearLayout body, MozillaSync.SavedLogin entry) {
        if (pendingPasswordUnlock != null || !activity.sync.getPasswordsEnabled()) return;
        activity.hideKeyboard();
        passwordRevealGeneration++;
        confirmPasswordDeviceCredential("Show saved password", "Confirm your screen lock to view this password.",
                verified -> { if (verified) revealSavedPassword(body, entry); });
    }

    @SuppressWarnings("deprecation") // Device credential confirmation also supports older Android releases.
    private void confirmPasswordDeviceCredential(String title, String description, Consumer<Boolean> done) {
        KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
        Intent unlock = keyguard == null ? null : keyguard.createConfirmDeviceCredentialIntent(title, description);
        if (unlock == null) {
            activity.toast("Set an Android screen lock to use saved passwords");
            done.accept(false);
            return;
        }
        pendingPasswordUnlock = done;
        try {
            activity.passwordUnlock.launch(unlock);
        } catch (ActivityNotFoundException unavailable) {
            pendingPasswordUnlock = null;
            activity.toast("Could not open Android screen lock confirmation");
            done.accept(false);
        }
    }

    void authenticatePasswordFill(CancellationSignal cancel, Consumer<Boolean> done) {
        authenticateFormFill(cancel, "Unlock password autofill", done);
    }

    void authenticateFormFill(CancellationSignal cancel, String title, Consumer<Boolean> done) {
        if (pendingPasswordUnlock != null) {
            done.accept(false);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int allowed = BiometricManager.Authenticators.BIOMETRIC_STRONG
                    | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
            BiometricManager biometrics = activity.getSystemService(BiometricManager.class);
            if (biometrics != null && biometrics.canAuthenticate(allowed) == BiometricManager.BIOMETRIC_SUCCESS) {
                new BiometricPrompt.Builder(activity).setTitle(title).setAllowedAuthenticators(allowed).build()
                        .authenticate(cancel, activity.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                                done.accept(true);
                            }
                            @Override public void onAuthenticationError(int code, CharSequence message) {
                                done.accept(false);
                            }
                        });
                return;
            }
        }
        confirmPasswordDeviceCredential(title, "Confirm your Android screen lock to continue.", done);
    }

    private void revealSavedPassword(LinearLayout body, MozillaSync.SavedLogin entry) {
        if (!body.isAttachedToWindow() || activity.isFinishing()) return;
        int generation = passwordRevealGeneration;
        activity.sync.readSavedPassword(entry.getId(), password -> {
            if (!activity.foreground || activity.isFinishing() || !body.isAttachedToWindow()
                    || generation != passwordRevealGeneration) return;
            if (password == null) {
                activity.toast("Could not load this password");
                return;
            }
            SereneDialog dialog = activity.trackPanel(new SereneDialog(activity, activity.ui, activity.accent(), activity.backdrop(),
                    true, R.drawable.ic_lock, entry.getOrigin()));
            excludePasswordContent(dialog);
            if (!entry.getUsername().isEmpty()) dialog.setMessage("Username\n" + entry.getUsername());
            dialog.body.addView(activity.browserSettings.section("Password"));
            TextView secret = activity.ui.text(password, 17, TEXT);
            secret.setTypeface(android.graphics.Typeface.MONOSPACE);
            secret.setTextDirection(View.TEXT_DIRECTION_LTR);
            secret.setSaveEnabled(false);
            secret.setPadding(activity.ui.dp(5), 0, activity.ui.dp(5), activity.ui.dp(5));
            dialog.body.addView(secret);
            dialog.onClose(() -> secret.setText(null));
            dialog.cancelButton("Done")
                    .secondaryButton("Copy", () -> {
                        copySavedPassword(activity, password);
                        if (Build.VERSION.SDK_INT < 33) activity.toast("Password copied");
                    })
                    .confirm("Edit", false, () -> editSavedPassword(body, entry, password)).show();
        });
    }

    static void copySavedPassword(Context context, String password) {
        ClipData clip = ClipData.newPlainText("Password", password);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        context.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
    }

    private void editSavedPassword(LinearLayout body, MozillaSync.SavedLogin entry, String previousPassword) {
        if (!activity.foreground || activity.isFinishing() || !body.isAttachedToWindow() || !activity.sync.getPasswordsEnabled()) return;
        boolean adding = entry == null;
        SereneDialog dialog = activity.trackPanel(new SereneDialog(activity, activity.ui, activity.accent(), activity.backdrop(),
                true, R.drawable.ic_lock, adding ? "Add password" : "Edit password"));
        excludePasswordContent(dialog);
        EditText website = adding ? passwordEditorField(dialog, "Website", "", InputType.TYPE_TEXT_VARIATION_URI) : null;
        if (adding) website.setHint("https://example.com");
        else dialog.setMessage(entry.getOrigin());
        EditText username = passwordEditorField(dialog, "Username", adding ? "" : entry.getUsername(),
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText password = passwordEditorField(dialog, "Password", adding ? "" : previousPassword,
                InputType.TYPE_TEXT_VARIATION_PASSWORD);
        dialog.onClose(() -> password.setText(null));
        dialog.cancelButton("Cancel");
        dialog.submitButton("Save", () -> {
            String origin = adding ? LoginPrompts.httpsOrigin(website.getText().toString().trim()) : entry.getOrigin();
            if (origin == null) {
                website.setError("Enter an HTTPS website");
                website.requestFocus();
                return;
            }
            String user = username.getText().toString();
            String secret = password.getText().toString();
            if (secret.isEmpty()) {
                password.setError("Enter a password");
                password.requestFocus();
                return;
            }
            if (!adding && user.equals(entry.getUsername()) && secret.equals(previousPassword)) {
                dialog.dismiss();
                return;
            }
            dialog.setSubmitEnabled(false);
            Consumer<String> saved = error -> {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                if (error == null) {
                    if (activity.sheet == dialog) activity.dismissSheet();
                    activity.scheduleChanges();
                    if (body.isAttachedToWindow() && activity.sheet == null) activity.show(Screen.PASSWORDS);
                    activity.toast("Password saved");
                } else if (dialog.isShowing()) {
                    dialog.setSubmitEnabled(true);
                    activity.toast(error);
                }
            };
            if (adding) activity.sync.addSavedLogin(origin, user, secret, saved);
            else activity.sync.updateSavedLogin(entry, previousPassword, user, secret, saved);
        });
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
    }

    private void excludePasswordContent(SereneDialog dialog) {
        dialog.body.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 29) {
            dialog.body.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        }
    }

    private EditText passwordEditorField(SereneDialog dialog, String label, String value, int inputType) {
        TextView heading = activity.browserSettings.section(label);
        EditText field = new EditText(dialog.getContext());
        field.setId(View.generateViewId());
        heading.setLabelFor(field.getId());
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | inputType);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setSaveEnabled(false);
        field.setTextSize(16);
        field.setTextColor(activity.ui.resolve(TEXT));
        field.setHintTextColor(activity.ui.resolve(MUTED));
        field.setBackground(activity.ui.surface(TILE, 12));
        field.setPadding(activity.ui.dp(12), activity.ui.dp(10), activity.ui.dp(12), activity.ui.dp(10));
        field.setText(value);
        dialog.body.addView(heading);
        dialog.body.addView(field);
        return field;
    }
}
