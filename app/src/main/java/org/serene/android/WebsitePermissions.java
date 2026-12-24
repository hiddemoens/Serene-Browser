package org.serene.android;

import android.Manifest;
import android.app.NotificationManager;
import android.content.pm.PackageManager;
import android.os.Build;
import android.net.Uri;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

import java.util.ArrayList;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

final class WebsitePermissions implements GeckoSession.PermissionDelegate {
    private static final Set<String> ANDROID_PERMISSIONS = Set.of(Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION);

    private final ComponentActivity activity;
    private final Supplier<GeckoSession> activeSession;
    private final Supplier<String> activeUrl;
    private final Function<String, SereneDialog> dialogs;
    private final ActivityResultLauncher<String[]> androidPermissions;
    private Runnable androidResult;
    private Runnable notificationResult;
    private final ActivityResultLauncher<String> notificationPermission;

    WebsitePermissions(ComponentActivity activity, Supplier<GeckoSession> activeSession,
                       Supplier<String> activeUrl, Function<String, SereneDialog> dialogs) {
        this.activity = activity;
        this.activeSession = activeSession;
        this.activeUrl = activeUrl;
        this.dialogs = dialogs;
        androidPermissions = activity.registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(), ignored -> {
                    Runnable callback = androidResult;
                    androidResult = null;
                    if (callback != null) activity.getWindow().getDecorView().post(callback);
                });
        notificationPermission = activity.registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), allowed -> {
                    Runnable callback = notificationResult;
                    notificationResult = null;
                    if (callback != null) activity.getWindow().getDecorView().post(callback);
                });
    }

    private boolean visible(GeckoSession session, String url) {
        return samePage(session, url);
    }

    private boolean samePage(GeckoSession session, String url) {
        return activeSession.get() == session && url != null && url.equals(activeUrl.get())
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    @Override public void onAndroidPermissionsRequest(GeckoSession session, String[] permissions, Callback callback) {
        String url = activeUrl.get();
        if (!visible(session, url) || permissions == null || permissions.length == 0 || androidResult != null) {
            callback.reject();
            return;
        }
        ArrayList<String> missing = new ArrayList<>();
        for (String permission : permissions) {
            if (!ANDROID_PERMISSIONS.contains(permission)) {
                callback.reject();
                return;
            }
            if (!granted(permission)) missing.add(permission);
        }
        if (missing.isEmpty()) {
            callback.grant();
            return;
        }
        if (missing.contains(Manifest.permission.ACCESS_FINE_LOCATION)
                && !missing.contains(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        androidResult = () -> {
            if (!samePage(session, url)) {
                callback.reject();
                return;
            }
            for (String permission : permissions) {
                if (!granted(permission) && !(Manifest.permission.ACCESS_FINE_LOCATION.equals(permission)
                        && granted(Manifest.permission.ACCESS_COARSE_LOCATION))) {
                    callback.reject();
                    return;
                }
            }
            callback.grant();
        };
        androidPermissions.launch(missing.toArray(new String[0]));
    }

    static String label(ContentPermission permission) {
        return switch (permission.permission) {
            case PERMISSION_GEOLOCATION -> "Location";
            case PERMISSION_DESKTOP_NOTIFICATION -> "Notifications";
            case PERMISSION_PERSISTENT_STORAGE -> "Persistent storage";
            case PERMISSION_STORAGE_ACCESS -> {
                String embedded = secureHost(permission.thirdPartyOrigin);
                yield embedded == null ? "Cross-site cookies" : "Cookies from " + embedded;
            }
            case PERMISSION_LOCAL_DEVICE_ACCESS -> "Local device access";
            case PERMISSION_LOCAL_NETWORK_ACCESS -> "Local network access";
            default -> null;
        };
    }

    private boolean granted(String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession session, ContentPermission permission) {
        String url = activeUrl.get();
        String host = secureHost(permission.uri);
        String access = switch (permission.permission) {
            case PERMISSION_GEOLOCATION -> "your location";
            case PERMISSION_DESKTOP_NOTIFICATION -> "send notifications";
            case PERMISSION_PERSISTENT_STORAGE -> "persistent storage";
            case PERMISSION_STORAGE_ACCESS -> "its cookies";
            case PERMISSION_LOCAL_DEVICE_ACCESS -> "services on this device";
            case PERMISSION_LOCAL_NETWORK_ACCESS -> "devices on your local network";
            default -> null;
        };
        if (access == null) return GeckoSession.PermissionDelegate.super.onContentPermissionRequest(session, permission);
        boolean notifications = permission.permission == PERMISSION_DESKTOP_NOTIFICATION;
        if (!visible(session, url) || host == null || (notifications && session.getSettings().getUsePrivateMode())) {
            return GeckoResult.fromValue(ContentPermission.VALUE_DENY);
        }
        String title = notifications ? "Allow " + host + " to send notifications?"
                : "Allow " + host + " access to " + access + "?";
        if (permission.permission == PERMISSION_STORAGE_ACCESS) {
            String embedded = secureHost(permission.thirdPartyOrigin);
            if (embedded == null) return GeckoResult.fromValue(ContentPermission.VALUE_DENY);
            title = "Allow " + embedded + " to use its cookies on " + host + "?";
        }

        GeckoResult<Integer> result = new GeckoResult<>();
        SereneDialog dialog = dialogs.apply(title);
        boolean[] answered = {false};
        dialog.secondaryButton("Block", () -> {
            answered[0] = true;
            result.complete(ContentPermission.VALUE_DENY);
        }).submitButton("Allow", () -> {
            answered[0] = true;
            if (!samePage(session, url)) {
                result.complete(ContentPermission.VALUE_PROMPT);
            } else if (notifications) {
                allowNotifications(session, url, result);
            } else {
                result.complete(ContentPermission.VALUE_ALLOW);
            }
            dialog.dismiss();
        });
        dialog.onClose(() -> {
            if (!answered[0]) result.complete(ContentPermission.VALUE_PROMPT);
        });
        permission.notifyShown();
        dialog.show();
        return result;
    }

    private void allowNotifications(GeckoSession session, String url, GeckoResult<Integer> result) {
        NotificationManager manager = activity.getSystemService(NotificationManager.class);
        Runnable finish = () -> result.complete(samePage(session, url) && manager.areNotificationsEnabled()
                ? ContentPermission.VALUE_ALLOW : ContentPermission.VALUE_PROMPT);
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            if (notificationResult != null || androidResult != null) {
                result.complete(ContentPermission.VALUE_PROMPT);
                return;
            }
            notificationResult = finish;
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            finish.run();
        }
    }

    @Override public void onMediaPermissionRequest(GeckoSession session, String uri, MediaSource[] video,
                                                   MediaSource[] audio, MediaCallback callback) {
        String url = activeUrl.get();
        String host = secureHost(uri);
        if (!visible(session, url) || host == null) {
            callback.reject();
            return;
        }
        MediaSource camera = firstSource(video, MediaSource.SOURCE_CAMERA);
        MediaSource microphone = firstSource(audio, MediaSource.SOURCE_MICROPHONE);
        if ((video != null && (camera == null || !granted(Manifest.permission.CAMERA)))
                || (audio != null && (microphone == null || !granted(Manifest.permission.RECORD_AUDIO)))
                || (camera == null && microphone == null)) {
            callback.reject();
            return;
        }

        String use = camera == null ? "microphone" : microphone == null ? "camera" : "camera and microphone";
        SereneDialog dialog = dialogs.apply("Allow " + host + " to use your " + use + "?");
        boolean[] answered = {false};
        dialog.cancelButton("Block").confirm("Allow", false, () -> {
            answered[0] = true;
            if (samePage(session, url)) callback.grant(camera, microphone);
            else callback.reject();
        });
        dialog.onClose(() -> {
            if (!answered[0]) callback.reject();
        });
        dialog.show();
    }

    private static MediaSource firstSource(MediaSource[] options, int type) {
        if (options != null) {
            for (MediaSource source : options) {
                if (source.source == type) return source;
            }
        }
        return null;
    }

    private static String secureHost(String uri) {
        if (uri == null) return null;
        Uri parsed = Uri.parse(uri);
        String host = parsed.getHost();
        if ("https".equalsIgnoreCase(parsed.getScheme())) return host;
        if ("http".equalsIgnoreCase(parsed.getScheme())
                && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host))) return host;
        return null;
    }
}
