package org.serene.android;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import androidx.core.app.NotificationCompat;

import org.mozilla.geckoview.WebNotification;
import org.mozilla.geckoview.WebNotificationDelegate;

public final class WebsiteNotifications implements WebNotificationDelegate {
    private static final String CHANNEL = "website_notifications";
    private static final String NOTIFICATION = "webNotification";
    private final Context context;
    private final NotificationManager manager;

    WebsiteNotifications(Context context) {
        this.context = context.getApplicationContext();
        manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Website notifications",
                NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override public void onShowNotification(WebNotification web) {
        if (web.privateBrowsing || !manager.areNotificationsEnabled()) {
            web.dismiss();
            return;
        }
        try {
            Notification notification = new NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_globe)
                    .setContentTitle(web.title)
                    .setContentText(web.text)
                    .setSubText(Uri.parse(web.origin == null ? "" : web.origin).getHost())
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(web.text))
                    .setContentIntent(PendingIntent.getActivity(context, 0,
                            intent(Open.class, web, "open"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                    .setDeleteIntent(PendingIntent.getBroadcast(context, 0,
                            intent(Dismiss.class, web, "dismiss"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                    .setAutoCancel(true)
                    .setSilent(web.silent)
                    .build();
            manager.notify(key(web), 0, notification);
            web.show();
        } catch (SecurityException unavailable) {
            web.dismiss();
        }
    }

    @Override public void onCloseNotification(WebNotification web) {
        manager.cancel(key(web), 0);
    }

    private Intent intent(Class<?> target, WebNotification web, String action) {
        return new Intent(context, target).setData(Uri.parse("serene-notification:" + action + ":" + Uri.encode(key(web))))
                .putExtra(NOTIFICATION, web);
    }

    private static String key(WebNotification web) {
        return web.origin + ":" + web.tag;
    }

    @SuppressWarnings("deprecation")
    private static WebNotification notification(Intent intent) {
        return intent.getParcelableExtra(NOTIFICATION);
    }

    public static final class Open extends Activity {
        @Override public void onCreate(Bundle state) {
            super.onCreate(state);
            WebNotification web = notification(getIntent());
            if (web != null) {
                startActivity(new Intent(this, BrowserActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                ((SereneApplication) getApplication()).getRuntime();
                web.click();
            }
            finish();
        }
    }

    public static final class Dismiss extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            WebNotification web = notification(intent);
            if (web != null) {
                ((SereneApplication) context.getApplicationContext()).getRuntime();
                web.dismiss();
            }
        }
    }
}
