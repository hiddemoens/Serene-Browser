package org.serene.android;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

record WebsiteApp(String name, String startUrl, String scope) {
    private static final String EXTRA_ID = "org.serene.android.WEBSITE_APP";
    private static final String PREFS = "website-apps";

    static WebsiteApp fromManifest(JSONObject manifest, String page) {
        String origin = origin(page);
        if (origin == null || manifest == null) return null;
        String display = manifest.optString("display");
        if (!"standalone".equals(display) && !"fullscreen".equals(display) && !"minimal-ui".equals(display)) return null;
        String start = manifest.optString("start_url", page);
        if (!origin.equals(origin(start))) return null;
        String scope = manifest.optString("scope");
        if (scope.isEmpty()) {
            String path = Uri.parse(start).getEncodedPath();
            scope = path == null || path.isEmpty() ? origin + "/" : origin + path.substring(0, path.lastIndexOf('/') + 1);
        }
        if (!origin.equals(origin(scope))) return null;
        String name = manifest.optString("short_name", manifest.optString("name", "")).trim();
        if (name.isEmpty()) name = Uri.parse(start).getHost();
        WebsiteApp app = new WebsiteApp(name, start, scope);
        return app.contains(start) && app.contains(page) ? app : null;
    }

    boolean contains(String url) {
        String origin = origin(scope);
        if (origin == null || !origin.equals(origin(url))) return false;
        String path = Uri.parse(url).getEncodedPath();
        String scopePath = Uri.parse(scope).getEncodedPath();
        return scopePath == null || scopePath.isEmpty() || (path == null ? "/" : path).startsWith(scopePath);
    }

    boolean pin(Context context) {
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null || !manager.isRequestPinShortcutSupported()) return false;
        String id = "webapp-" + UUID.nameUUIDFromBytes(scope.getBytes(StandardCharsets.UTF_8));
        String label = name.substring(0, Math.min(60, name.length()));
        try {
            JSONObject data = new JSONObject().put("name", name).put("start", startUrl).put("scope", scope);
            if (!context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(id, data.toString()).commit()) return false;
            Intent launch = new Intent(Intent.ACTION_VIEW, Uri.parse(startUrl), context, BrowserActivity.class).putExtra(EXTRA_ID, id);
            ShortcutInfo info = new ShortcutInfo.Builder(context, id).setShortLabel(label)
                    .setIcon(Icon.createWithResource(context, R.mipmap.ic_serene)).setIntent(launch).build();
            return manager.requestPinShortcut(info, null);
        } catch (IllegalStateException | IllegalArgumentException | JSONException unavailable) {
            return false;
        }
    }

    static WebsiteApp fromShortcut(Context context, Intent intent) {
        String id = intent.getStringExtra(EXTRA_ID);
        if (id == null) return null;
        String saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(id, null);
        if (saved == null) return null;
        try {
            JSONObject data = new JSONObject(saved);
            WebsiteApp app = new WebsiteApp(data.getString("name"), data.getString("start"), data.getString("scope"));
            return app.startUrl.equals(intent.getDataString()) && app.contains(app.startUrl) ? app : null;
        } catch (JSONException unavailable) {
            return null;
        }
    }

    private static String origin(String value) {
        if (value == null) return null;
        String https = LoginPrompts.httpsOrigin(value);
        if (https != null) return https;
        Uri uri = Uri.parse(value);
        String host = uri.getHost();
        if (!"http".equals(uri.getScheme()) || uri.getUserInfo() != null
                || !("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "[::1]".equals(host))) return null;
        return "http://" + host + (uri.getPort() < 0 || uri.getPort() == 80 ? "" : ":" + uri.getPort());
    }
}
