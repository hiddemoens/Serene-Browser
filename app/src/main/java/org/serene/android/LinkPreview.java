package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;

final class LinkPreview extends Dialog {
    final GeckoSession session;
    private final SereneChrome ui;
    private final GeckoView page;
    private final TextView address;
    private boolean openInTab;

    LinkPreview(Activity activity, SereneChrome ui, GeckoSession session, String url, Runnable openTab, Runnable openSplit) {
        super(activity);
        this.ui = ui;
        this.session = session;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(.42f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setCanceledOnTouchOutside(true);

        LinearLayout body = ui.column();
        body.setBackground(ui.surface(PANEL, 22));
        body.setClipToOutline(true);
        LinearLayout header = ui.row();
        header.addView(ui.icon(R.drawable.ic_close, MUTED, "Close preview", this::dismiss), ui.dp(48), ui.dp(48));
        address = ui.title("", 14);
        address.setSingleLine(true);
        address.setEllipsize(TextUtils.TruncateAt.END);
        setAddress(url);
        header.addView(address, new LinearLayout.LayoutParams(0, -2, 1));

        TextView open = ui.title("Open in tab", 14);
        open.setGravity(Gravity.CENTER);
        open.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        ui.action(open, Color.TRANSPARENT, 14, () -> {
            openInTab = true;
            dismiss();
            openTab.run();
        });
        header.addView(open, -2, ui.dp(48));
        body.addView(header);
        if (openSplit != null) {
            TextView split = ui.title("Open in split", 14);
            split.setGravity(Gravity.CENTER);
            ui.action(split, Color.TRANSPARENT, 14, () -> {
                openInTab = true;
                dismiss();
                openSplit.run();
            });
            body.addView(split, -1, ui.dp(44));
        }

        page = new GeckoView(activity);
        page.setActivityContextDelegate(() -> activity);
        page.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        page.setSession(session);
        body.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(body);
    }

    void setAddress(String url) {
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        String port = uri.getPort() == -1 ? "" : ":" + uri.getPort();
        address.setText(host == null ? url : ("http".equalsIgnoreCase(uri.getScheme()) ? "http://" : "") + host + port);
    }

    void resize(int width, int height) {
        getWindow().setLayout(Math.min(Math.max(1, width - ui.dp(32)), ui.dp(560)), Math.max(1, height * 4 / 5));
    }

    @Override protected void onStop() {
        page.releaseSession();
        if (!openInTab && session.isOpen()) session.close();
        super.onStop();
    }
}
