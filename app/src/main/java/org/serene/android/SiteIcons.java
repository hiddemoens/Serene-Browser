package org.serene.android;

import android.graphics.Bitmap;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.util.LruCache;
import android.widget.ImageView;

import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoWebExecutor;
import org.mozilla.geckoview.WebRequest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import org.mozilla.gecko.util.ImageDecoder;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class SiteIcons {
    private static final String PICKER = "chrome://browser/skin/zen-icons/selectable/";
    private static final int MAX_EMBEDDED_ICON = 4194304;
    private final GeckoWebExecutor web;
    private final File cache;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> icons = new LruCache<>(96);
    private final HashSet<String> requested = new HashSet<>();

    SiteIcons(Context context, GeckoRuntime runtime) {
        web = new GeckoWebExecutor(runtime);
        cache = context.getCacheDir();
    }

    private static int bundled(String host) {
        if (host == null) return 0;
        return switch (host) {
            case "github.com" -> R.drawable.site_github;
            case "mail.google.com" -> R.drawable.site_gmail;
            case "calendar.google.com" -> R.drawable.site_calendar;
            case "youtube.com", "www.youtube.com", "m.youtube.com" -> R.drawable.site_youtube;
            default -> 0;
        };
    }

    private static String origin(Uri uri) {
        return uri.getScheme() + "://" + uri.getEncodedAuthority();
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final java.util.Map<String, java.util.List<java.lang.ref.WeakReference<ImageView>>> waiting =
            new java.util.HashMap<>();

    private static void display(ImageView view, Bitmap bitmap) {
        view.setImageBitmap(bitmap);
        if (view.getTag() instanceof android.view.View placeholder)
            placeholder.setVisibility(android.view.View.INVISIBLE);
    }

    static String pickerIcon(String name) {
        return PICKER + name + ".svg";
    }

    static int pickerDrawable(Context context, String icon) {
        if (!icon.startsWith(PICKER)) return 0;
        String file = icon.substring(PICKER.length());
        if (!file.matches("[a-z0-9-]+\\.svg")) return 0;
        String resource = "zen_picker_" + file.substring(0, file.length() - 4).replace('-', '_');
        return context.getResources().getIdentifier(resource, "drawable", context.getPackageName());
    }

    static String customIcon(String icon) {
        return icon.startsWith(PICKER) || (icon.startsWith("data:image/") && icon.length() <= MAX_EMBEDDED_ICON)
                ? icon : "";
    }

    boolean bindCustom(ImageView view, String icon, int tint) {
        int resource = pickerDrawable(view.getContext(), icon);
        if (resource != 0) {
            view.setImageResource(resource);
            view.setColorFilter(tint);
            if (view.getTag() instanceof android.view.View placeholder)
                placeholder.setVisibility(android.view.View.INVISIBLE);
            return true;
        }
        if (decoder.isShutdown() || !icon.startsWith("data:image/") || icon.length() > MAX_EMBEDDED_ICON)
            return false;
        view.clearColorFilter();
        String key = "custom:" + UUID.nameUUIDFromBytes(icon.getBytes(StandardCharsets.UTF_8));
        Bitmap decoded = icons.get(key);
        if (decoded != null) display(view, decoded);
        else {
            var listeners = waiting.computeIfAbsent(key, ignored -> new java.util.ArrayList<>());
            listeners.removeIf(ref -> ref.get() == null);
            listeners.add(new java.lang.ref.WeakReference<>(view));
            if (requested.add(key)) decoder.execute(() -> {
                Bitmap existing = cached(key);
                Bitmap glyph = existing == null ? textIcon(icon) : existing;
                if (glyph != null) store(key, glyph);
                else ui.post(() -> decodeImage(key, icon, () -> {
                    waiting.remove(key);
                    requested.remove(key);
                }));
            });
        }
        return true;
    }

    void bindSpace(ImageView view, String icon, int tint) {
        if (bindCustom(view, icon, tint)) return;
        if (!SpaceIcons.isEmoji(icon) && (icon.isEmpty() || icon.length() > 32
                || icon.codePoints().anyMatch(c -> c < 0x2300 && c != 0x200d))) return;
        String key = "space:" + tint + ":" + icon;
        Bitmap bitmap = icons.get(key);
        if (bitmap == null) {
            bitmap = glyph(icon, tint);
            icons.put(key, bitmap);
        }
        view.clearColorFilter();
        display(view, bitmap);
    }

    void bind(ImageView view, String url, String tileId, boolean essential) {
        Uri uri = Uri.parse(url);
        String site = origin(uri);
        String key = tileId == null ? site : tileId;
        int resource = bundled(uri.getHost());
        if (resource != 0) {
            view.setImageResource(resource);
            ((android.view.View) view.getTag()).setVisibility(android.view.View.INVISIBLE);
        }
        Bitmap icon = icons.get(key);
        if (icon != null) {
            display(view, icon);
            return;
        }
        var listeners = waiting.computeIfAbsent(key, ignored -> new java.util.ArrayList<>());
        listeners.removeIf(ref -> ref.get() == null);
        listeners.add(new java.lang.ref.WeakReference<>(view));
        if (decoder.isShutdown()) return;
        decoder.execute(() -> {
            Bitmap saved = cached(key);
            if (saved == null && tileId != null) saved = cached(site);
            if (saved == null) {
                if (essential && resource == 0 && fallbackAllowed(url))
                    ui.post(() -> {
                        if (icons.get(key) == null) requestIcon(uri, key);
                    });
                return;
            }
            Bitmap result = saved;
            ui.post(() -> {
                if (icons.get(key) == null) display(view, result);
                else display(view, icons.get(key));
            });
        });
    }

    private Bitmap cached(String key) {
        Bitmap icon = icons.get(key);
        if (icon != null) return icon;
        try (InputStream stream = new FileInputStream(file(key))) {
            icon = BitmapFactory.decodeStream(stream);
            if (icon != null) icons.put(key, icon);
            return icon;
        } catch (IOException absent) { return null; }
    }

    private void store(String key, Bitmap bitmap) {
        if (bitmap == null || decoder.isShutdown()) return;
        icons.put(key, bitmap);
        ui.post(() -> {
            if (key.startsWith("custom:")) requested.remove(key);
            var views = waiting.remove(key);
            if (views != null) for (var ref : views) {
                ImageView view = ref.get();
                if (view != null) display(view, bitmap);
            }
        });
        try (FileOutputStream stream = new FileOutputStream(file(key))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } catch (IOException ignored) { /* A missing cache file is recoverable. */ }
    }

    private File file(String site) {
        return new File(cache, "favicon-" + UUID.nameUUIDFromBytes(site.getBytes(StandardCharsets.UTF_8)));
    }

    // Ignore external icon URLs. Only the Essential’s own origin can supply a missing favicon.
    void importIcons(String records, String uid, java.util.Map<String, String> aliases) {
        if (decoder.isShutdown()) return;
        decoder.execute(() -> {
            try {
                JSONArray all = new JSONArray(records);
                int embedded = 0, glyphs = 0, missing = 0;
                for (int i = 0; i < all.length(); i++) {
                    JSONObject record = all.getJSONObject(i);
                    if (!"tab".equals(record.optString("kind"))) continue;
                    JSONObject data = record.optJSONObject("data");
                    if (data == null || !data.optBoolean("pinned")) continue;
                    if (data.optBoolean("hasStaticIcon") && !customIcon(data.optString("icon")).isEmpty()) continue;
                    String id = record.getString("id");
                    String key = aliases.getOrDefault(id, DesktopSpaces.prefix(uid) + id);
                    String icon = data.optString("icon");
                    String url = data.optString("url");
                    if (!icon.startsWith("data:image/") || icon.length() > MAX_EMBEDDED_ICON) {
                        missing++;
                        if (data.optBoolean("essential") && cached(key) == null && fallbackAllowed(url))
                            ui.post(() -> requestIcon(Uri.parse(url), key));
                        continue;
                    }
                    embedded++;
                    Bitmap glyph = textIcon(icon);
                    if (glyph != null) {
                        glyphs++;
                        store(key, glyph);
                        continue;
                    }
                    ui.post(() -> {
                        if (decoder.isShutdown()) return;
                        ImageDecoder.instance().decode(icon, 96).accept(image -> {
                            if (image != null && !decoder.isShutdown()) decoder.execute(() -> store(key, image));
                        }, failure -> android.util.Log.i("SereneSync", "Embedded icon unavailable"));
                    });
                }
                if (BuildConfig.DEBUG) android.util.Log.i("SereneSync", "Embedded icons " + embedded
                        + ", glyphs " + glyphs + ", missing " + missing);
            } catch (JSONException ignored) { /* Icons are optional. */ }
        });
    }

    // Text-only SVG favicons (often a single emoji) need platform font fallback.
    static Bitmap textIcon(String data) {
        String header = "data:image/svg+xml;base64,";
        if (!data.startsWith(header) || data.length() > 1024) return null;
        try {
            String xml = new String(android.util.Base64.decode(data.substring(header.length()),
                    android.util.Base64.DEFAULT), StandardCharsets.UTF_8);
            java.util.regex.Matcher text = java.util.regex.Pattern.compile(
                    "(?s)\\s*<svg\\b[^>]*>\\s*<text\\b[^>]*>([^<>&]{1,16})</text>\\s*</svg>\\s*").matcher(xml);
            if (!text.matches()) return null;
            String label = text.group(1).trim();
            if (label.isEmpty()) return null;
            return glyph(label, SereneChrome.TEXT);
        } catch (IllegalArgumentException invalid) { return null; }
    }

    private static Bitmap glyph(String label, int tint) {
        Bitmap bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(80);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(tint);
        float width = paint.measureText(label);
        if (width > 90) paint.setTextSize(80 * 90 / width);
        canvas.drawText(label, 48, 48 - (paint.ascent() + paint.descent()) / 2, paint);
        return bitmap;
    }

    static boolean fallbackAllowed(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && uri.getUserInfo() == null && host != null
                    && (uri.getPort() == -1 || uri.getPort() == 443)
                    && host.matches("(?i)[a-z0-9.-]+[.][a-z]{2,}")
                    && !host.matches("(?i).*\\.(localhost|local|internal|lan|home|invalid|test|onion)");
        } catch (IllegalArgumentException invalid) { return false; }
    }

    void visited(String url) {
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null
                || uri.getHost() == null || bundled(uri.getHost()) != 0) return;
        requestIcon(uri, origin(uri));
    }

    private void requestIcon(Uri uri, String key) {
        if (decoder.isShutdown() || !requested.add(key)) return;
        String site = origin(uri);
        Runnable failed = () -> requested.remove(key);
        Runnable discover = () -> fetch(site + "/", 128 * 1024, true, bytes -> {
            String image = discoverIcon(site, new String(bytes, StandardCharsets.UTF_8));
            if (image == null) {
                ui.post(failed);
                return;
            }
            if (image.startsWith("data:image/")) {
                Bitmap glyph = textIcon(image);
                if (glyph != null) store(key, glyph);
                else ui.post(() -> decodeImage(key, image, failed));
            } else {
                ui.post(() -> fetch(image, 512 * 1024, false, icon -> decodeBytes(key, icon, failed), failed));
            }
        }, failed);
        // No secondary request for regular page visits.
        Runnable fallback = key.equals(site) ? () -> {} : discover;
        fetch(site + "/favicon.ico", 512 * 1024, false, bytes -> decodeBytes(key, bytes, fallback), fallback);
    }

    static String discoverIcon(String site, String html) {
        var document = org.jsoup.Jsoup.parse(html);
        java.net.URI base = java.net.URI.create(site + "/");
        for (var link : document.select("link[rel][href]")) {
            String rel = link.attr("rel").trim().toLowerCase(java.util.Locale.ROOT);
            if (!rel.equals("icon") && !rel.equals("shortcut icon") && !rel.equals("apple-touch-icon")) continue;
            String href = link.attr("href").trim();
            if (href.startsWith("data:image/")) return href;
            if (href.isEmpty() || href.contains("\\")) continue;
            try {
                java.net.URI target = base.resolve(href);
                if ("https".equals(target.getScheme()) && base.getRawAuthority().equals(target.getRawAuthority())
                        && target.getUserInfo() == null && !"/".equals(target.getPath()))
                    return target.toASCIIString();
            } catch (IllegalArgumentException ignored) { /* Skip malformed icon links. */ }
        }
        return null;
    }

    // Only the site origin and same-origin images. No account data, page URL, cookies or redirects.
    @android.annotation.SuppressLint("WrongConstant")
    private void fetch(String url, int limit, boolean head, java.util.function.Consumer<byte[]> done, Runnable failed) {
        if (decoder.isShutdown()) return;
        WebRequest request = new WebRequest.Builder(url).build();
        web.fetch(request, GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS | GeckoWebExecutor.FETCH_FLAGS_NO_REDIRECTS)
                .accept(response -> {
                    if (response.body == null || decoder.isShutdown() || response.statusCode != 200) {
                        if (response.body != null) try { response.body.close(); } catch (IOException ignored) {}
                        failed.run();
                        return;
                    }
                    decoder.execute(() -> {
                        try (InputStream input = response.body; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                            byte[] buffer = new byte[8192];
                            int count;
                            while ((count = input.read(buffer)) != -1) {
                                bytes.write(buffer, 0, count);
                                if (bytes.size() >= limit) {
                                    if (!head) throw new IOException("Icon too large");
                                    break;
                                }
                            }
                            if (bytes.size() == 0) throw new IOException("Empty response");
                            done.accept(bytes.toByteArray());
                        } catch (IOException invalid) { ui.post(failed); }
                    });
                }, failure -> failed.run());
    }

    private void decodeBytes(String key, byte[] bytes, Runnable failed) {
        String mime = bytes.length > 4 && bytes[0] == (byte) 137 ? "png" :
                (bytes[0] == '<' ? "svg+xml" : "x-icon");
        String data = "data:image/" + mime + ";base64," +
                android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
        ui.post(() -> decodeImage(key, data, failed));
    }

    private void decodeImage(String key, String data, Runnable failed) {
        if (decoder.isShutdown()) return;
        ImageDecoder.instance().decode(data, 96).accept(image -> {
            if (image == null) failed.run();
            else if (!decoder.isShutdown()) decoder.execute(() -> store(key, image));
        }, failure -> failed.run());
    }

    void close() {
        decoder.shutdown();
    }
}
