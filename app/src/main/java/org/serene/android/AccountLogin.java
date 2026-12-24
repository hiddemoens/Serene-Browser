package org.serene.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.net.Uri;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;

import java.util.UUID;

/** An isolated, short-lived session owns the Firefox Accounts OAuth callback. */
final class AccountLogin implements WebExtension.MessageDelegate, WebExtension.PortDelegate {
    private final Activity activity;
    private final GeckoRuntime runtime;
    private final MozillaSync sync;
    private final String context = UUID.randomUUID().toString();
    private final Dialog dialog;
    private final GeckoSession session;
    private final GeckoView view;
    private final TextView hint;
    private final TextView restart;
    private final boolean pairing;
    private WebExtension.Port current;
    private boolean completing;
    private boolean startedPair;
    private boolean retry;
    private final Runnable timeout = () -> showFailure("Mozilla hasn’t responded. Tap Restart to try again.");

    AccountLogin(Activity activity, GeckoRuntime runtime, MozillaSync sync, boolean pairing,
                 Runnable refresh, Runnable restartLogin) {
        this.activity = activity;
        this.runtime = runtime;
        this.sync = sync;
        this.pairing = pairing;
        dialog = new Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        SereneChrome ui = new SereneChrome(activity);
        LinearLayout root = ui.column();
        root.setBackgroundColor(SereneChrome.PANEL);
        root.setFitsSystemWindows(true);
        LinearLayout bar = ui.row();
        bar.addView(ui.icon(R.drawable.ic_close, Color.WHITE, "Cancel sign-in", dialog::dismiss),
                new LinearLayout.LayoutParams(ui.dp(48), ui.dp(52)));
        TextView title = ui.title("accounts.firefox.com", 16);
        title.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        restart = ui.title("Restart", 15);
        restart.setTextColor(SereneChrome.COLORS[0]);
        restart.setGravity(Gravity.CENTER);
        ui.action(restart, Color.TRANSPARENT, 12, () -> {
            if (completing || sync.getBusy()) return;
            retry = true;
            dialog.dismiss();
        });
        bar.addView(restart, new LinearLayout.LayoutParams(ui.dp(88), ui.dp(48)));
        root.addView(bar);
        hint = ui.text("Connecting to Mozilla…", 14, SereneChrome.MUTED);
        hint.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(12));
        hint.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(hint);
        view = new GeckoView(activity);
        view.setActivityContextDelegate(() -> activity);
        view.setBackgroundColor(Color.WHITE);
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        dialog.setContentView(root);
        session = new GeckoSession(new GeckoSessionSettings.Builder().contextId(context).build());
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession session, LoadRequest request) {
                return allowed(request.uri) ? GeckoResult.allow() : GeckoResult.deny();
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStop(GeckoSession session, boolean success) {
                if (!success && current == null) showFailure("Couldn’t load Mozilla. Check your connection and restart.");
            }
        });
        dialog.setOnDismissListener(ignored -> {
            hint.removeCallbacks(timeout);
            current = null;
            view.releaseSession();
            if (session.isOpen()) session.close();
            runtime.getStorageController().clearDataForSessionContext(context);
            if (activity.isDestroyed() || activity.isFinishing()) return;
            if (retry) restartLogin.run();
            else refresh.run();
        });
    }

    private void showFailure(String text) {
        if (!dialog.isShowing() || completing) return;
        hint.removeCallbacks(timeout);
        hint.setText(text);
        hint.setTextColor(SereneChrome.COLORS[0]);
    }

    static boolean allowed(String url) {
        if (url == null) return false;
        Uri uri = Uri.parse(url);
        return "https".equals(uri.getScheme()) && ("accounts.firefox.com".equals(uri.getEncodedAuthority())
                || "accounts.firefox.com:443".equals(uri.getEncodedAuthority()));
    }

    static boolean pairingLink(String url) {
        if (!allowed(url) || url.length() > 2048) return false;
        Uri uri = Uri.parse(url);
        if (!"/pair".equals(uri.getEncodedPath()) || uri.getQuery() != null || uri.getFragment() == null) return false;
        Uri params = Uri.parse("https://accounts.firefox.com/?" + uri.getEncodedFragment());
        for (String key : new String[]{"channel_id", "channel_key"}) {
            if (params.getQueryParameters(key).size() != 1
                    || !params.getQueryParameter(key).matches("[a-zA-Z0-9_-]+={0,2}")) return false;
        }
        return params.getQueryParameterNames().size() == 2 ||
                (params.getQueryParameterNames().size() == 3 && params.getQueryParameters("v").size() == 1
                        && "2".equals(params.getQueryParameter("v")));
    }

    void open(String url) {
        if (!allowed(url)) throw new IllegalArgumentException("Invalid Mozilla origin");
        dialog.show();
        hint.postDelayed(timeout, 15000);
        runtime.getWebExtensionController().ensureBuiltIn("resource://android/assets/account/",
                "account@serene.android").accept(extension -> activity.runOnUiThread(() -> {
            if (!dialog.isShowing()) return;
            session.open(runtime);
            session.getWebExtensionController().setMessageDelegate(extension, this, "sereneAccount");
            view.setSession(session);
            session.loadUri(url);
        }), failure -> activity.runOnUiThread(() -> showFailure("Couldn’t start Mozilla sign-in. Tap Restart.")));
    }

    void close() {
        dialog.dismiss();
    }

    @Override public void onConnect(WebExtension.Port port) {
        var sender = port.sender;
        if (sender.session != session || !sender.isTopLevel() || !allowed(sender.url)
                || !dialog.isShowing() || !"sereneAccount".equals(port.name)) {
            port.disconnect();
            return;
        }
        current = port;
        port.setDelegate(this);
        Log.i("SereneSync", "Account channel connected");
    }

    @Override public void onDisconnect(WebExtension.Port port) {
        if (current != port || completing) return;
        current = null;
        hint.removeCallbacks(timeout);
        hint.postDelayed(timeout, 10000);
    }

    private void reply(WebExtension.Port port, JSONObject request, JSONObject data) throws JSONException {
        if (port != current || !dialog.isShowing()) return;
        port.postMessage(new JSONObject().put("command", request.getString("command"))
                .put("messageId", request.optString("messageId")).put("data", data));
    }

    @Override public void onPortMessage(Object message, WebExtension.Port port) {
        if (port != current || !dialog.isShowing() || completing || !(message instanceof JSONObject payload)) return;
        try {
            switch (payload.getString("command")) {
                case "delivered":
                    hint.removeCallbacks(timeout);
                    hint.setTextColor(SereneChrome.MUTED);
                    hint.setText(pairing ? "Confirm pairing on both devices." :
                            "If passkeys stall, tap Restart and use email and password.");
                    Log.i("SereneSync", "fxaccounts:can_link_account".equals(payload.optString("reply"))
                            ? "Link reply delivered" : "Status reply delivered");
                    break;
                case "fxaccounts:fxa_status":
                    JSONObject capabilities = new JSONObject().put("engines", new JSONArray().put("tabs"));
                    if (pairing) capabilities.put("pairingVersion", 2);
                    reply(port, payload, new JSONObject().put("capabilities", capabilities)
                            .put("signedInUser", JSONObject.NULL));
                    break;
                case "fxaccounts:can_link_account":
                    reply(port, payload, new JSONObject().put("ok", !sync.getConnected()));
                    break;
                case "fxaccounts:oauth_flow_is_active":
                    reply(port, payload, new JSONObject().put("isActive", sync.getPending()));
                    break;
                case "fxaccounts:pair_oauth_start":
                    if (pairing && !startedPair) beginPair(port, payload);
                    break;
                case "fxaccounts:oauth_login":
                    String code = payload.getString("code");
                    String state = payload.getString("state");
                    if (!sync.getPending() || code.isEmpty() || state.isEmpty()) return;
                    completing = true;
                    restart.setEnabled(false);
                    hint.setText("Finishing sign-in…");
                    sync.complete(code, state, error -> {
                        if (error != null) Toast.makeText(activity, error, Toast.LENGTH_LONG).show();
                        dialog.dismiss();
                    });
                    break;
            }
        } catch (JSONException invalid) {
            showFailure("Incomplete Mozilla response. Tap Restart.");
        }
    }

    private void beginPair(WebExtension.Port port, JSONObject request) {
        startedPair = true;
        sync.beginPair(url -> {
            try {
                Uri auth = Uri.parse(url);
                JSONObject params = new JSONObject();
                for (String name : new String[]{"state", "scope", "code_challenge", "code_challenge_method", "keys_jwk"}) {
                    String value = auth.getQueryParameter(name);
                    if (value == null) throw new JSONException("Incomplete pairing request");
                    params.put(name, value);
                }
                reply(port, request, params);
            } catch (JSONException invalid) {
                showFailure("Couldn’t prepare pairing. Restart and scan a new code.");
            }
        }, error -> {
            if (error != null) showFailure(error);
        });
    }
}
