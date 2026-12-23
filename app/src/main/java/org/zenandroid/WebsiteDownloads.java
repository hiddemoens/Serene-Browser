package org.zenandroid;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.webkit.URLUtil;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import org.mozilla.geckoview.WebResponse;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

final class WebsiteDownloads {
    private final ComponentActivity activity;
    private final Consumer<String> message;
    private final ActivityResultLauncher<Intent> saveAs;
    private WebResponse pending;

    WebsiteDownloads(ComponentActivity activity, Consumer<String> message) {
        this.activity = activity;
        this.message = message;
        saveAs = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            WebResponse download = pending;
            pending = null;
            if (download == null) return;
            Uri target = result.getData() == null ? null : result.getData().getData();
            if (result.getResultCode() != Activity.RESULT_OK || target == null || !"content".equals(target.getScheme())) {
                discard(download);
                return;
            }
            new Thread(() -> write(download, target), "Zen website download").start();
        });
    }

    void save(WebResponse response) {
        if (response.body == null) return;
        if (pending != null) {
            discard(response);
            message.accept("Finish choosing where to save the previous download");
            return;
        }

        String mime = response.headers.get("Content-Type");
        mime = mime == null ? "application/octet-stream" : mime.split(";", 2)[0].trim();
        if (!mime.matches("[a-zA-Z0-9!#$&^_.+-]+/[a-zA-Z0-9!#$&^_.+-]+")) mime = "application/octet-stream";
        String filename = URLUtil.guessFileName(response.uri, response.headers.get("Content-Disposition"), mime);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, filename);
        pending = response;
        try {
            saveAs.launch(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            pending = null;
            discard(response);
            message.accept("File picker unavailable");
        }
    }

    void close() {
        if (pending != null) discard(pending);
        pending = null;
    }

    static void discard(WebResponse response) {
        if (response.body == null) return;
        try {
            response.body.close();
        } catch (IOException ignored) {}
    }

    private void write(WebResponse response, Uri target) {
        String status;
        try (InputStream input = response.body; var output = activity.getContentResolver().openOutputStream(target)) {
            if (output == null) throw new IOException("Unable to open destination");
            byte[] buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            status = "Download saved";
        } catch (IOException | SecurityException failure) {
            status = "Could not save download";
        }
        String text = status;
        activity.runOnUiThread(() -> message.accept(text));
    }
}
