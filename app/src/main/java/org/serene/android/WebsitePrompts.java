package org.serene.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.ClipData;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.format.DateFormat;
import android.widget.EditText;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.FileProvider;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

class WebsitePrompts implements GeckoSession.PromptDelegate {
    private final ComponentActivity activity;
    private final SereneChrome ui;
    private final Function<String, SereneDialog> dialogs;
    private final Supplier<GeckoSession> activeSession;
    private final ActivityResultLauncher<Intent> documentPicker;
    private final ActivityResultLauncher<Intent> shareSheet;
    private final File captureDirectory;
    private final File uploadDirectory;
    private final ActivityResultLauncher<String> photoPermission;
    private Consumer<Boolean> photoPermissionResult;
    private Function<ActivityResult, GeckoResult<PromptResponse>> externalResponse;
    private GeckoResult<PromptResponse> externalResult;

    WebsitePrompts(ComponentActivity activity, SereneChrome ui, Function<String, SereneDialog> dialogs,
                   Supplier<GeckoSession> activeSession) {
        this.activity = activity;
        this.ui = ui;
        this.dialogs = dialogs;
        this.activeSession = activeSession;
        captureDirectory = new File(activity.getCacheDir(), "web-captures");
        File[] abandoned = captureDirectory.listFiles(file -> file.lastModified() < System.currentTimeMillis() - 86_400_000);
        if (abandoned != null) {
            for (File file : abandoned) file.delete();
        }
        uploadDirectory = new File(activity.getCacheDir(), "web-uploads");
        File[] expiredUploads = uploadDirectory.listFiles(file ->
                file.lastModified() < System.currentTimeMillis() - 86_400_000);
        if (expiredUploads != null) {
            for (File directory : expiredUploads) removeUpload(directory);
        }
        documentPicker = activity.registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), this::finishExternal);
        shareSheet = activity.registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), this::finishExternal);
        photoPermission = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), allowed -> {
            Consumer<Boolean> callback = photoPermissionResult;
            photoPermissionResult = null;
            if (callback != null) activity.getWindow().getDecorView().post(() -> callback.accept(allowed));
        });
    }

    private boolean visible(GeckoSession session) {
        return activeSession.get() == session && !activity.isFinishing() && !activity.isDestroyed();
    }

    private GeckoResult<PromptResponse> show(SereneDialog dialog, BasePrompt prompt, GeckoResult<PromptResponse> result) {
        dialog.onClose(() -> complete(prompt, result, prompt::dismiss));
        prompt.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt dismissed) { dialog.dismiss(); }
            @Override public void onPromptUpdate(BasePrompt updated) { dialog.dismiss(); }
        });
        dialog.show();
        return result;
    }

    private static void complete(BasePrompt prompt, GeckoResult<PromptResponse> result,
                                 Supplier<PromptResponse> response) {
        if (!prompt.isComplete()) result.complete(response.get());
    }

    private GeckoResult<PromptResponse> decision(GeckoSession session, BasePrompt prompt, String title,
                                                 String message, String accept, Supplier<PromptResponse> response) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply(title);
        if (message != null && !message.trim().isEmpty()) dialog.setMessage(message);
        dialog.cancelButton("Cancel").confirm(accept, false, () -> complete(prompt, result, response));
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession session, AlertPrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply("Website message").setMessage(prompt.message);
        dialog.confirm("OK", false, () -> complete(prompt, result, prompt::dismiss));
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession session, ButtonPrompt prompt) {
        return decision(session, prompt, "Website confirmation", prompt.message, "OK",
                () -> prompt.confirm(ButtonPrompt.Type.POSITIVE));
    }

    @Override public GeckoResult<PromptResponse> onBeforeUnloadPrompt(GeckoSession session, BeforeUnloadPrompt prompt) {
        return decision(session, prompt, "Leave this page?", "Changes you made may be lost.", "Leave",
                () -> prompt.confirm(AllowOrDeny.ALLOW));
    }

    @Override public GeckoResult<PromptResponse> onRepostConfirmPrompt(GeckoSession session, RepostConfirmPrompt prompt) {
        return decision(session, prompt, "Resubmit form?", "The site may repeat your previous action.", "Resubmit",
                () -> prompt.confirm(AllowOrDeny.ALLOW));
    }

    @Override public GeckoResult<PromptResponse> onPopupPrompt(GeckoSession session, PopupPrompt prompt) {
        // Gecko calls this when its popup blocker intercepts a request.
        return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY));
    }

    @Override public GeckoResult<PromptResponse> onRedirectPrompt(GeckoSession session, RedirectPrompt prompt) {
        String host = webHost(prompt.targetUri);
        if (host == null) return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY));
        return decision(session, prompt, "Follow blocked redirect?", host, "Continue",
                () -> prompt.confirm(AllowOrDeny.ALLOW));
    }

    private static String webHost(String uri) {
        if (uri == null) return null;
        Uri target = Uri.parse(uri);
        return "https".equalsIgnoreCase(target.getScheme()) || "http".equalsIgnoreCase(target.getScheme())
                ? target.getHost() : null;
    }

    @Override public GeckoResult<PromptResponse> onWebAuthnRelatedOriginPrompt(
            GeckoSession session, WebAuthnRelatedOriginPrompt prompt) {
        return decision(session, prompt, prompt.isCreate ? "Create passkey?" : "Use passkey?",
                prompt.origin + " is requesting a passkey for " + prompt.rpId + ".", "Continue",
                () -> prompt.confirm(AllowOrDeny.ALLOW));
    }

    @Override public GeckoResult<PromptResponse> onRequestCertificate(GeckoSession session, CertificateRequest prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        android.security.KeyChain.choosePrivateKeyAlias(activity, alias -> activity.runOnUiThread(() ->
                complete(prompt, result, () -> alias != null && activeSession.get() == session
                        ? prompt.confirm(alias) : prompt.dismiss())), null, prompt.issuers, prompt.host, -1, null);
        return result;
    }

    @Override public GeckoResult<PromptResponse> onSelectIdentityCredentialProvider(
            GeckoSession session, IdentityCredential.ProviderSelectorPrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        String[] providers = new String[prompt.providers.length];
        for (int i = 0; i < providers.length; i++) {
            providers[i] = prompt.providers[i].name + "\n" + prompt.providers[i].domain;
        }
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply("Choose sign-in provider");
        dialog.setItems(providers, (window, index) ->
                complete(prompt, result, () -> prompt.confirm(prompt.providers[index].id)));
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onSelectIdentityCredentialAccount(
            GeckoSession session, IdentityCredential.AccountSelectorPrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        String[] accounts = new String[prompt.accounts.length];
        for (int i = 0; i < accounts.length; i++) {
            accounts[i] = prompt.accounts[i].name + "\n" + prompt.accounts[i].email;
        }
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply("Sign in with " + prompt.provider.domain);
        dialog.setItems(accounts, (window, index) ->
                complete(prompt, result, () -> prompt.confirm(prompt.accounts[index].id)));
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onShowPrivacyPolicyIdentityCredential(
            GeckoSession session, IdentityCredential.PrivacyPolicyPrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply("Share account information?");
        dialog.setMessage("Continue with " + prompt.providerDomain + " on " + prompt.host + "?");
        addPolicyLink(dialog, "Privacy policy", prompt.privacyPolicyUrl);
        addPolicyLink(dialog, "Terms of service", prompt.termsOfServiceUrl);
        dialog.cancelButton("Cancel").confirm("Continue", false,
                () -> complete(prompt, result, () -> prompt.confirm(true)));
        return show(dialog, prompt, result);
    }

    private void addPolicyLink(SereneDialog dialog, String label, String url) {
        if (webHost(url) == null) return;
        var link = dialog.ui.text(label, 15, SereneChrome.TEXT);
        link.setPadding(dialog.ui.dp(8), dialog.ui.dp(10), dialog.ui.dp(8), dialog.ui.dp(10));
        dialog.ui.action(link, SereneChrome.TILE, 12, () -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException ignored) {}
        });
        dialog.body.addView(link);
    }

    @Override public GeckoResult<PromptResponse> onFolderUploadPrompt(GeckoSession session, FolderUploadPrompt prompt) {
        return decision(session, prompt, "Upload folder?", prompt.directoryName, "Upload",
                () -> prompt.confirm(AllowOrDeny.ALLOW));
    }

    @Override public GeckoResult<PromptResponse> onTextPrompt(GeckoSession session, TextPrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply("Website prompt").setMessage(prompt.message);
        EditText field = addField(dialog, "", prompt.defaultValue, InputType.TYPE_CLASS_TEXT);
        dialog.cancelButton("Cancel").confirm("OK", false,
                () -> complete(prompt, result, () -> prompt.confirm(field.getText().toString())));
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onAuthPrompt(GeckoSession session, AuthPrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        android.net.Uri target = Uri.parse(prompt.authOptions.uri == null ? "" : prompt.authOptions.uri);
        String host = target.getHost();
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply(host == null ? "Website authentication" : "Sign in to " + host);
        boolean onlyPassword = (prompt.authOptions.flags & AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0;
        EditText username = onlyPassword ? null
                : addField(dialog, "Username", prompt.authOptions.username, InputType.TYPE_CLASS_TEXT);
        EditText password = addField(dialog, "Password", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        dialog.cancelButton("Cancel").confirm("Sign in", false, () -> complete(prompt, result,
                () -> username == null ? prompt.confirm(password.getText().toString())
                        : prompt.confirm(username.getText().toString(), password.getText().toString())));
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onColorPrompt(GeckoSession session, ColorPrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply("Choose color");
        EditText field = addField(dialog, "#RRGGBB", prompt.defaultValue, InputType.TYPE_CLASS_TEXT);
        dialog.cancelButton("Cancel").submitButton("Select", () -> {
            String color = field.getText().toString().trim();
            if (!color.matches("#[0-9a-fA-F]{6}")) {
                field.setError("Enter a color as #RRGGBB");
                return;
            }
            complete(prompt, result, () -> prompt.confirm(color.toLowerCase(Locale.ROOT)));
            dialog.dismiss();
        });
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onDateTimePrompt(GeckoSession session, DateTimePrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        int type = prompt.type;
        if (type == DateTimePrompt.Type.MONTH || type == DateTimePrompt.Type.WEEK) {
            return periodPrompt(prompt);
        }
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        LocalDate date = LocalDate.now();
        LocalTime time = LocalTime.now();
        String[] parts = (prompt.defaultValue == null ? "" : prompt.defaultValue).split("T", -1);
        try {
            if (type != DateTimePrompt.Type.TIME) date = LocalDate.parse(parts[0]);
        } catch (DateTimeParseException ignored) {}
        try {
            if (type == DateTimePrompt.Type.TIME || parts.length == 2) time = LocalTime.parse(parts[parts.length - 1]);
        } catch (DateTimeParseException ignored) {}
        if (type == DateTimePrompt.Type.TIME) {
            showTime(prompt, result, time, "");
            return result;
        }
        LocalTime initialTime = time;
        boolean[] continueToTime = {false};
        DatePickerDialog picker = new DatePickerDialog(activity, (view, year, month, day) -> {
            ui.haptics.play(view.getRootView());
            String value = LocalDate.of(year, month + 1, day).toString();
            if (type == DateTimePrompt.Type.DATETIME_LOCAL) {
                continueToTime[0] = true;
                showTime(prompt, result, initialTime, value + "T");
            } else {
                complete(prompt, result, () -> prompt.confirm(value));
            }
        }, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        setDateLimit(picker, prompt.minValue, true);
        setDateLimit(picker, prompt.maxValue, false);
        picker.setOnDismissListener(ignored -> {
            if (!continueToTime[0]) complete(prompt, result, prompt::dismiss);
        });
        showPicker(prompt, picker);
        return result;
    }

    private static void setDateLimit(DatePickerDialog picker, String value, boolean minimum) {
        if (value == null || value.length() < 10) return;
        try {
            long millis = LocalDate.parse(value.substring(0, 10)).atStartOfDay(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli();
            if (minimum && millis <= picker.getDatePicker().getMaxDate()) picker.getDatePicker().setMinDate(millis);
            if (!minimum && millis >= picker.getDatePicker().getMinDate()) picker.getDatePicker().setMaxDate(millis);
        } catch (DateTimeParseException ignored) {}
    }

    private void showTime(DateTimePrompt prompt, GeckoResult<PromptResponse> result, LocalTime time, String date) {
        TimePickerDialog picker = new TimePickerDialog(activity, (view, hour, minute) -> {
            ui.haptics.play(view.getRootView());
            complete(prompt, result, () -> prompt.confirm(date + LocalTime.of(hour, minute)
                    .format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))));
        }, time.getHour(), time.getMinute(), DateFormat.is24HourFormat(activity));
        picker.setOnDismissListener(ignored -> complete(prompt, result, prompt::dismiss));
        showPicker(prompt, picker);
    }

    private void showPicker(BasePrompt prompt, AlertDialog picker) {
        prompt.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt dismissed) { picker.dismiss(); }
            @Override public void onPromptUpdate(BasePrompt updated) { picker.dismiss(); }
        });
        picker.show();
        // Android validates the positive action before invoking the date or time callback.
        ui.bindClick(picker.getButton(AlertDialog.BUTTON_NEGATIVE), picker::cancel);
    }

    private GeckoResult<PromptResponse> periodPrompt(DateTimePrompt prompt) {
        boolean month = prompt.type == DateTimePrompt.Type.MONTH;
        String format = month ? "YYYY-MM" : "YYYY-Www";
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply(month ? "Choose month" : "Choose week");
        EditText field = addField(dialog, format, prompt.defaultValue, InputType.TYPE_CLASS_TEXT);
        dialog.cancelButton("Cancel").submitButton("Select", () -> {
            String value = field.getText().toString().trim();
            if (!value.matches(month ? "[0-9]{4}-(0[1-9]|1[0-2])" : "[0-9]{4}-W(0[1-9]|[1-4][0-9]|5[0-3])")) {
                field.setError("Use " + format);
                return;
            }
            complete(prompt, result, () -> prompt.confirm(value));
            dialog.dismiss();
        });
        return show(dialog, prompt, result);
    }

    @Override public GeckoResult<PromptResponse> onFilePrompt(GeckoSession session, FilePrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        if (prompt.type != FilePrompt.Type.FOLDER && prompt.capture != FilePrompt.Capture.NONE
                && externalResult == null && photoPermissionResult == null && acceptsPhotoCapture(prompt)) {
            if (activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                GeckoResult<PromptResponse> captured = capturePhoto(session, prompt);
                if (captured != null) return captured;
            } else {
                GeckoResult<PromptResponse> result = new GeckoResult<>();
                photoPermissionResult = allowed -> {
                    if (prompt.isComplete()) {
                        result.complete(null);
                        return;
                    }
                    if (!visible(session)) {
                        result.complete(prompt.dismiss());
                        return;
                    }
                    GeckoResult<PromptResponse> capture = allowed ? capturePhoto(session, prompt) : null;
                    GeckoResult<PromptResponse> next = capture == null ? pickDocuments(session, prompt) : capture;
                    next.accept(result::complete, result::completeExceptionally);
                };
                photoPermission.launch(Manifest.permission.CAMERA);
                return result;
            }
        }
        return pickDocuments(session, prompt);
    }

    private GeckoResult<PromptResponse> pickDocuments(GeckoSession session, FilePrompt prompt) {
        boolean folder = prompt.type == FilePrompt.Type.FOLDER;
        Intent intent = new Intent(folder ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
        if (!folder) {
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            if (prompt.mimeTypes != null && prompt.mimeTypes.length != 0) {
                intent.putExtra(Intent.EXTRA_MIME_TYPES, prompt.mimeTypes);
            }
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == FilePrompt.Type.MULTIPLE);
        }
        return launchAsync(documentPicker, intent, prompt, result -> {
            if (activeSession.get() != session || result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
                return GeckoResult.fromValue(prompt.dismiss());
            }
            Intent data = result.getData();
            ArrayList<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    Uri uri = data.getClipData().getItemAt(i).getUri();
                    if (uri != null && "content".equals(uri.getScheme())) uris.add(uri);
                }
            } else if (data.getData() != null && "content".equals(data.getData().getScheme())) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) return GeckoResult.fromValue(prompt.dismiss());
            if (folder) return GeckoResult.fromValue(prompt.confirm(activity, uris.get(0)));
            return stageUploads(session, prompt, uris);
        });
    }

    private GeckoResult<PromptResponse> stageUploads(GeckoSession session, FilePrompt prompt,
                                                      ArrayList<Uri> uris) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        new Thread(() -> {
            ArrayList<File> directories = new ArrayList<>();
            ArrayList<Uri> files = new ArrayList<>();
            try {
                Files.createDirectories(uploadDirectory.toPath());
                for (Uri uri : uris) {
                    File directory = Files.createTempDirectory(uploadDirectory.toPath(), "selection-").toFile();
                    directories.add(directory);
                    File file = new File(directory, uploadName(uri));
                    try (var input = activity.getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IOException("Selected document is unavailable");
                        Files.copy(input, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                    files.add(Uri.fromFile(file));
                }
            } catch (IOException | RuntimeException unavailable) {
                for (File directory : directories) removeUpload(directory);
                files.clear();
            }
            activity.runOnUiThread(() -> {
                if (prompt.isComplete() || !visible(session) || files.isEmpty()) {
                    for (File directory : directories) removeUpload(directory);
                    result.complete(prompt.isComplete() ? null : prompt.dismiss());
                    return;
                }
                result.complete(prompt.type == FilePrompt.Type.MULTIPLE
                        ? prompt.confirm(activity, files.toArray(new Uri[0]))
                        : prompt.confirm(activity, files.get(0)));
            });
        }, "Website file upload").start();
        return result;
    }

    private String uploadName(Uri uri) {
        try (var cursor = activity.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty() && !name.equals(".") && !name.equals("..")
                        && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf(0) < 0) {
                    return name;
                }
            }
        }
        return "upload";
    }

    private static void removeUpload(File directory) {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) file.delete();
        }
        directory.delete();
    }

    private static boolean acceptsPhotoCapture(FilePrompt prompt) {
        if (prompt.mimeTypes == null || prompt.mimeTypes.length == 0) return false;
        for (String type : prompt.mimeTypes) {
            if (!"image/*".equals(type) && !"image/jpeg".equals(type) && !".jpg".equals(type) && !".jpeg".equals(type)) {
                return false;
            }
        }
        return true;
    }

    private GeckoResult<PromptResponse> capturePhoto(GeckoSession session, FilePrompt prompt) {
        Intent capture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (capture.resolveActivity(activity.getPackageManager()) == null) return null;
        if (!captureDirectory.isDirectory() && !captureDirectory.mkdirs()) return null;

        File photo;
        try {
            photo = File.createTempFile("photo-", ".jpg", captureDirectory);
        } catch (IOException unavailable) {
            return null;
        }
        Uri output = FileProvider.getUriForFile(activity, activity.getPackageName() + ".webcapture", photo);
        capture.putExtra(MediaStore.EXTRA_OUTPUT, output);
        capture.setClipData(ClipData.newRawUri("Photo", output));
        capture.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        return launch(documentPicker, capture, prompt, result -> {
            if (activeSession.get() != session || result.getResultCode() != Activity.RESULT_OK || photo.length() == 0) {
                photo.delete();
                return prompt.dismiss();
            }
            return prompt.type == FilePrompt.Type.MULTIPLE
                    ? prompt.confirm(activity, new Uri[]{Uri.fromFile(photo)})
                    : prompt.confirm(activity, Uri.fromFile(photo));
        });
    }

    @Override public GeckoResult<PromptResponse> onSharePrompt(GeckoSession session, SharePrompt prompt) {
        if (!visible(session)) return GeckoResult.fromValue(prompt.dismiss());
        String text = prompt.text == null ? "" : prompt.text;
        if (prompt.uri != null) text = text.isEmpty() ? prompt.uri : text + "\n" + prompt.uri;
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, prompt.title).putExtra(Intent.EXTRA_TEXT, text);
        return launch(shareSheet, Intent.createChooser(share, null), prompt,
                result -> prompt.confirm(result.getResultCode() == Activity.RESULT_OK
                        ? SharePrompt.Result.SUCCESS : SharePrompt.Result.ABORT));
    }

    private GeckoResult<PromptResponse> launch(ActivityResultLauncher<Intent> launcher, Intent intent,
                                               BasePrompt prompt, Function<ActivityResult, PromptResponse> response) {
        return launchAsync(launcher, intent, prompt, value -> GeckoResult.fromValue(response.apply(value)));
    }

    private GeckoResult<PromptResponse> launchAsync(ActivityResultLauncher<Intent> launcher, Intent intent,
                                                    BasePrompt prompt,
                                                    Function<ActivityResult, GeckoResult<PromptResponse>> response) {
        if (externalResult != null) return GeckoResult.fromValue(prompt.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        externalResult = result;
        externalResponse = value -> prompt.isComplete() ? GeckoResult.fromValue(null) : response.apply(value);
        try {
            launcher.launch(intent);
        } catch (ActivityNotFoundException | SecurityException exhausted) {
            externalResult = null;
            externalResponse = null;
            result.complete(prompt.dismiss());
        }
        return result;
    }

    private void finishExternal(ActivityResult value) {
        GeckoResult<PromptResponse> result = externalResult;
        Function<ActivityResult, GeckoResult<PromptResponse>> response = externalResponse;
        externalResult = null;
        externalResponse = null;
        if (result != null) {
            activity.getWindow().getDecorView().post(() ->
                    response.apply(value).accept(result::complete, result::completeExceptionally));
        }
    }

    private static EditText addField(SereneDialog dialog, String label, String value, int type) {
        EditText field = new EditText(dialog.getContext());
        field.setSingleLine(true);
        field.setSaveEnabled(false);
        field.setHint(label);
        field.setInputType(type);
        field.setText(value);
        field.setTextColor(dialog.ui.resolve(SereneChrome.TEXT));
        field.setHintTextColor(dialog.ui.resolve(SereneChrome.MUTED));
        dialog.body.addView(field);
        return field;
    }
}
