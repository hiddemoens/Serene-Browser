package org.serene.qa;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.browser.customtabs.CustomTabsCallback;
import androidx.browser.customtabs.CustomTabsClient;
import androidx.browser.customtabs.CustomTabsIntent;
import androidx.browser.customtabs.CustomTabsServiceConnection;

public final class LinkCaller extends Activity {
    private CustomTabsServiceConnection connection;
    private boolean bound;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String browser = getIntent().getStringExtra("browser");
        Uri url = Uri.parse(getIntent().getStringExtra("url"));
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 160, 32, 32);
        setContentView(layout);

        TextView status = new TextView(this);
        status.setText("External link caller");
        layout.addView(status);
        Button view = new Button(this);
        view.setText("Launch ACTION_VIEW");
        view.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, url).setPackage(browser)));
        layout.addView(view);
        Button custom = new Button(this);
        custom.setText("Launch Custom Tab");
        custom.setEnabled(false);
        layout.addView(custom);

        connection = new CustomTabsServiceConnection() {
            @Override public void onCustomTabsServiceConnected(ComponentName name, CustomTabsClient client) {
                if (!client.warmup(0)) return;
                var session = client.newSession(new CustomTabsCallback() {
                    @Override public void onNavigationEvent(int event, Bundle extras) {
                        if (event == TAB_HIDDEN) status.setText("Custom Tab closed");
                    }
                });
                if (session == null) return;
                custom.setOnClickListener(v -> new CustomTabsIntent.Builder(session).build()
                        .launchUrl(LinkCaller.this, url));
                custom.setEnabled(true);
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                custom.setEnabled(false);
            }
        };
        bound = CustomTabsClient.bindCustomTabsService(this, browser, connection);
    }

    @Override protected void onDestroy() {
        if (bound) unbindService(connection);
        super.onDestroy();
    }
}
