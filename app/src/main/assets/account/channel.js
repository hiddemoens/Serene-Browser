// Firefox Accounts WebChannel. Only the dedicated login session accepts this port.
if (window === window.top && location.origin === "https://accounts.firefox.com") {
  const port = browser.runtime.connectNative("sereneAccount");
  const commands = new Set(["fxaccounts:fxa_status", "fxaccounts:can_link_account",
    "fxaccounts:oauth_login", "fxaccounts:pair_oauth_start", "fxaccounts:oauth_flow_is_active"]);
  port.onMessage.addListener(message => {
    window.dispatchEvent(new CustomEvent("WebChannelMessageToContent", {
      detail: JSON.stringify({id: "account_updates", message})
    }));
    if (message.command === "fxaccounts:fxa_status" ||
        message.command === "fxaccounts:can_link_account") {
      port.postMessage({command: "delivered", reply: message.command});
    }
  });
  window.addEventListener("WebChannelMessageToChrome", event => {
    if (typeof event.detail !== "string") return;
    let envelope;
    try { envelope = JSON.parse(event.detail); } catch { return; }
    if (envelope?.id !== "account_updates" || !commands.has(envelope.message?.command)) return;
    const {command, messageId, data} = envelope.message;
    const request = {command, messageId};
    // Never forward the email, password, session token or key material.
    if (command === "fxaccounts:oauth_login") {
      if (!data?.code || !data?.state) return;
      request.code = data.code;
      request.state = data.state;
    }
    port.postMessage(request);
  });
}
