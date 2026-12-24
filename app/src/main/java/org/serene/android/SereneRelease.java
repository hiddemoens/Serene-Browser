package org.serene.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/** Standalone APK for the device's preferred supported architecture. */
record SereneRelease(String version, String url, long size, String digest) {
    // Repository IDs stay stable when GitHub changes the repository name or owner.
    private static final String LATEST_RELEASE = "https://api.github.com/repositories/1507516011/releases/latest";
    private static final String PART = "(0|[1-9][0-9]{0,8})";
    private static final String VERSION = PART + "\\." + PART + "\\." + PART;

    static boolean newer(String version, String installed) {
        if (version == null || !version.matches(VERSION) || !installed.matches(VERSION)) return false;
        String[] a = version.split("\\."), b = installed.split("\\.");
        for (int i = 0; i < 3; i++) {
            int difference = Integer.parseInt(a[i]) - Integer.parseInt(b[i]);
            if (difference != 0) return difference > 0;
        }
        return false;
    }

    static SereneRelease parse(JSONObject release, String installed, String... supported) throws JSONException, IOException {
        String tag = release.getString("tag_name");
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null;
        if (!tag.matches("v" + VERSION)) throw new IOException("Unexpected release tag");
        String version = tag.substring(1);
        if (!newer(version, installed)) return null;

        String abi = null;
        for (String candidate : supported) {
            if (candidate.equals("arm64-v8a") || candidate.equals("armeabi-v7a") || candidate.equals("x86_64")) {
                abi = candidate;
                break;
            }
        }
        if (abi == null) throw new IOException("Unsupported architecture");
        String name = "Serene-Browser-" + tag + "-" + abi + ".apk";
        var page = Pattern.compile("(https://github\\.com/[A-Za-z0-9-]+/[A-Za-z0-9_.-]+)/releases/tag/"
                + Pattern.quote(tag)).matcher(release.getString("html_url"));
        if (!page.matches()) throw new IOException("Unexpected GitHub release URL");
        String url = page.group(1) + "/releases/download/" + tag + "/" + name;
        JSONArray assets = release.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (!name.equals(asset.optString("name")) || !url.equals(asset.optString("browser_download_url"))) continue;
            long size = asset.getLong("size");
            String digest = asset.optString("digest");
            if (size > 0 && size < 2L * 1024 * 1024 * 1024 && digest.matches("sha256:[a-fA-F0-9]{64}"))
                return new SereneRelease(version, url, size, digest.substring(7));
        }
        throw new IOException("Missing APK or checksum");
    }

    static SereneRelease latest() throws IOException, JSONException {
        HttpURLConnection connection = connect(LATEST_RELEASE);
        try {
            int status = connection.getResponseCode();
            if (status == 404) throw new FileNotFoundException("No releases yet");
            if (status != 200) throw new IOException("GitHub unavailable");
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (data.size() + n > 1024 * 1024) throw new IOException("Release metadata too large");
                    data.write(buffer, 0, n);
                }
                return parse(new JSONObject(data.toString("UTF-8")), BuildConfig.VERSION_NAME, Build.SUPPORTED_ABIS);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection connect(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestProperty("User-Agent", "Serene-Browser");
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setUseCaches(false);
        return connection;
    }

    void download(File file, IntConsumer progress) throws Exception {
        HttpURLConnection connection = connect(url);
        try {
            if (connection.getResponseCode() != 200 || !"https".equals(connection.getURL().getProtocol()))
                throw new IOException("Download unavailable");
            try (InputStream input = connection.getInputStream(); OutputStream output = new FileOutputStream(file)) {
                copyVerified(input, output, progress);
            }
        } finally {
            connection.disconnect();
        }
    }

    void copyVerified(InputStream input, OutputStream output, IntConsumer progress) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        long received = 0;
        int n, last = -1;
        while ((n = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            received += n;
            if (received > size) throw new IOException("APK larger than advertised");
            output.write(buffer, 0, n);
            sha.update(buffer, 0, n);
            int percent = (int) (received * 100 / size);
            if (percent != last) progress.accept(last = percent);
        }
        StringBuilder actual = new StringBuilder();
        for (byte value : sha.digest()) actual.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        if (received != size || !digest.equalsIgnoreCase(actual.toString())) throw new IOException("APK checksum mismatch");
    }

    @SuppressWarnings("deprecation")
    static String verify(Context context, File apk) throws PackageManager.NameNotFoundException {
        PackageManager manager = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        PackageInfo update = manager.getPackageArchiveInfo(apk.getPath(), flags);
        if (update == null || !installed.packageName.equals(update.packageName)
                || !newer(update.versionName, installed.versionName)
                || !compatible(code(installed), signatures(installed), code(update), signatures(update)))
            throw new SecurityException("Invalid update");
        return update.versionName;
    }

    static boolean compatible(long currentCode, Signature[] current, long nextCode, Signature[] next) {
        return nextCode > currentCode && current != null && current.length == 1 && Arrays.equals(current, next);
    }

    @SuppressWarnings("deprecation")
    private static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signatures(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }
}
