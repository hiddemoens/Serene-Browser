package org.serene.android;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;

import java.net.URISyntaxException;
import java.util.Locale;

record ExternalAppLink(Intent intent, Uri fallback, boolean webLink) {
    static ExternalAppLink parse(String url) {
        Uri target = Uri.parse(url).normalizeScheme();
        String scheme = target.getScheme();
        if (scheme == null) return null;
        boolean webLink = isWebScheme(scheme);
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
            if (!webLink && fallback == null) fallback = target;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                intent.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER | Intent.FLAG_ACTIVITY_REQUIRE_DEFAULT);
            }
        }
        return new ExternalAppLink(intent, fallback, webLink);
    }

    boolean offerForWebNavigation(String source, boolean redirect) {
        String host = intent.getData().getHost();
        return webLink && !"github.com".equalsIgnoreCase(host) && !"www.github.com".equalsIgnoreCase(host)
                && (redirect || !host.equalsIgnoreCase(Uri.parse(source).getHost()));
    }

    String rememberHost() {
        return webLink && "https".equals(intent.getScheme())
                ? intent.getData().getHost().toLowerCase(Locale.ROOT) : null;
    }

    ActivityInfo webApp(Context context) {
        if (!isWebScheme(intent.getScheme())) return null;
        PackageManager packages = context.getPackageManager();
        ResolveInfo resolved = packages.resolveActivity(intent,
                PackageManager.MATCH_DEFAULT_ONLY | PackageManager.GET_RESOLVED_FILTER);
        // A site-specific filter distinguishes a deep link from a general-purpose browser or chooser.
        if (resolved == null || resolved.activityInfo == null || resolved.filter == null
                || resolved.filter.countDataAuthorities() == 0
                || context.getPackageName().equals(resolved.activityInfo.packageName)) return null;
        return resolved.activityInfo;
    }

    private static boolean isWebScheme(String scheme) {
        return "https".equals(scheme) || "http".equals(scheme);
    }

    private static boolean validWebUri(Uri uri) {
        return uri.getHost() != null && !uri.getHost().isEmpty() && uri.getUserInfo() == null;
    }
}
