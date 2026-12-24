package org.serene.android;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import java.net.URISyntaxException;

record ExternalAppLink(Intent intent, Uri fallback, boolean webLink) {
    static ExternalAppLink parse(String url) {
        Uri target = Uri.parse(url).normalizeScheme();
        String scheme = target.getScheme();
        if (scheme == null) return null;
        boolean webLink = isWebScheme(scheme);
        if (webLink && ("github.com".equalsIgnoreCase(target.getHost())
                || "www.github.com".equalsIgnoreCase(target.getHost()))) return null;
        String packageName = null;
        Uri fallback = null;
        if ("intent".equals(scheme)) {
            try {
                Intent parsed = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                target = parsed.getData();
                if (target == null) return null;
                target = target.normalizeScheme();
                packageName = parsed.getPackage();
                String fallbackUrl = parsed.getStringExtra("browser_fallback_url");
                if (fallbackUrl != null) {
                    Uri candidate = Uri.parse(fallbackUrl).normalizeScheme();
                    if (isWebScheme(candidate.getScheme()) && validWebUri(candidate)) fallback = candidate;
                }
            } catch (URISyntaxException | IllegalArgumentException malformed) {
                return null;
            }
        }

        scheme = target.getScheme();
        if (scheme == null) return null;
        switch (scheme) {
            case "about", "android-app", "android.resource", "blob", "chrome", "content", "data",
                    "file", "intent", "javascript", "jar", "moz-extension", "resource", "view-source" -> {
                return null;
            }
            default -> { }
        }

        // A web link should stay in Gecko unless Android can directly open a non-browser app.
        Intent intent = new Intent(Intent.ACTION_VIEW, target)
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(packageName);
        if (isWebScheme(scheme)) {
            if (!validWebUri(target)) return null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                intent.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER | Intent.FLAG_ACTIVITY_REQUIRE_DEFAULT);
            } else if (packageName == null) {
                return null;
            }
        }
        return new ExternalAppLink(intent, fallback, webLink);
    }

    private static boolean isWebScheme(String scheme) {
        return "https".equals(scheme) || "http".equals(scheme);
    }

    private static boolean validWebUri(Uri uri) {
        return uri.getHost() != null && !uri.getHost().isEmpty() && uri.getUserInfo() == null;
    }
}
