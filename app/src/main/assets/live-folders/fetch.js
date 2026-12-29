if (window === window.top && ["http:", "https:"].includes(location.protocol) &&
    location.hash === "#serene-live-folder-fetch") {
  const port = browser.runtime.connectNative("sereneLiveFolders");
  const abort = new AbortController();
  let active = true;
  let started = false;
  port.onDisconnect.addListener(() => {
    active = false;
    abort.abort();
  });
  port.onMessage.addListener(async message => {
    if (started) return;
    started = true;
    const timeout = setTimeout(() => abort.abort(), 20000);
    try {
      if (message.preview) {
        if (!Array.isArray(message.urls) || message.urls.length !== 1) throw new Error("Invalid preview request");
        // On retry, let the hidden provider page initialize its signed-in session first.
        if (message.waitForLoad && document.readyState !== "complete") {
          await new Promise(resolve => {
            window.addEventListener("load", resolve, {once: true, signal: abort.signal});
            abort.signal.addEventListener("abort", resolve, {once: true});
            setTimeout(resolve, 8000);
          });
          if (abort.signal.aborted) throw abort.signal.reason;
        }
        const body = await serenePinPreview(message.preview, message.urls[0], abort.signal);
        if (active) port.postMessage({responses: [body]});
        return;
      }
      if (!Array.isArray(message.urls) || message.urls.length < 1 || message.urls.length > 3) {
        throw new Error("Invalid request");
      }
      const responses = [];
      for (const address of message.urls) {
        const url = new URL(address);
        if (url.origin !== location.origin ||
            (message.github && (url.origin !== "https://github.com" ||
              !["/issues/assigned", "/pulls"].includes(url.pathname)))) {
          throw new Error("Invalid Live Folder source");
        }
        const response = await fetch(url.href, {
          credentials: "same-origin",
          cache: "no-store",
          headers: {Accept: message.github ? (url.pathname === "/pulls" ? "application/json,text/html" : "text/html")
            : "application/atom+xml,application/rss+xml,application/xml,text/xml"},
          signal: abort.signal
        });
        const destination = new URL(response.url);
        if (message.github && (destination.origin !== url.origin || destination.pathname.startsWith("/login") ||
            response.status === 401 || response.status === 404)) {
          throw new Error("Sign in to GitHub in this Space's Container, then refresh");
        }
        if (response.status !== 200) throw new Error(`Source returned HTTP ${response.status}`);
        const reader = response.body.getReader();
        const chunks = [];
        let size = 0;
        try {
          while (true) {
            const {done, value} = await reader.read();
            if (done) break;
            size += value.byteLength;
            if (size > 5 * 1024 * 1024) throw new Error("Source response exceeds the 5 MB limit");
            chunks.push(value);
          }
        } finally {
          await reader.cancel();
        }
        const bytes = new Uint8Array(size);
        let offset = 0;
        for (const chunk of chunks) {
          bytes.set(chunk, offset);
          offset += chunk.byteLength;
        }
        const head = new TextDecoder("windows-1252").decode(bytes.subarray(0, 8192));
        const declared = head.match(/<\?xml[^>]*encoding=["']([^"']+)/i) ||
          head.match(/<meta\s+charset=["']?([a-z0-9_-]+)/i);
        const header = (response.headers.get("content-type") || "").match(/charset=["' ]*([^;"' ]+)/i);
        const encoding = bytes[0] === 0xff && bytes[1] === 0xfe ? "utf-16le"
          : bytes[0] === 0xfe && bytes[1] === 0xff ? "utf-16be"
          : bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf ? "utf-8"
          : declared?.[1] || header?.[1] || "utf-8";
        const body = new TextDecoder(encoding).decode(bytes);
        responses.push(body);
      }
      if (active) port.postMessage({responses});
    } catch (error) {
      if (active) port.postMessage({error: message.preview
        ? (abort.signal.aborted ? "Preview timed out. Try again."
          : message.preview === "GMAIL" ? "Gmail’s unread mail feed could not be loaded. Check your sign-in in this Container."
          : "Could not load the preview. Check your sign-in and access in this Container.")
        : error.name === "AbortError" ? "Live Folder refresh timed out. Try again." : error.message});
    } finally {
      clearTimeout(timeout);
    }
  });
}
