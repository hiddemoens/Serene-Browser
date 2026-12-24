(() => {
  const port = browser.runtime.connectNative("sereneSpaceRouting");
  let rules = [];
  let autoGlance = false;
  let nextId = 0;
  const pending = new Map();
  const resizeStyle = new CSSStyleSheet();
  resizeStyle.replaceSync(":root { scrollbar-width: none !important; }");
  let restoreScrollbars;

  function showScrollbars() {
    document.adoptedStyleSheets = document.adoptedStyleSheets.filter(sheet => sheet !== resizeStyle);
  }

  function normalize(value) {
    return value.trim().replace(/^https?:\/\//i, "").replace(/^www\./i, "").replace(/\/$/, "");
  }

  port.onMessage.addListener(message => {
    if (typeof message.splitResizing === "boolean") {
      clearTimeout(restoreScrollbars);
      if (message.splitResizing) {
        if (!document.adoptedStyleSheets.includes(resizeStyle)) document.adoptedStyleSheets.push(resizeStyle);
        restoreScrollbars = setTimeout(showScrollbars, 10000);
      } else {
        restoreScrollbars = setTimeout(showScrollbars, 280);
      }
      return;
    }
    if (Array.isArray(message.rules)) {
      autoGlance = message.autoGlance === true;
      rules = message.rules.flatMap(rule => {
        const reference = rule.reference.toLowerCase();
        if (rule.matchType === "contains") return [{...rule, test: url => url.toLowerCase().includes(reference)}];
        if (rule.matchType === "equal-to") return [{...rule, test: url => normalize(url.toLowerCase()) === normalize(reference)}];
        try {
          const pattern = new RegExp(rule.reference, "i");
          return [{...rule, test: url => pattern.test(url)}];
        } catch {
          return [];
        }
      });
      return;
    }
    const href = pending.get(message.id);
    pending.delete(message.id);
    if (href && !message.handled) location.assign(href);
  });

  port.onDisconnect.addListener(() => {
    clearTimeout(restoreScrollbars);
    showScrollbars();
    rules = [];
    autoGlance = false;
    pending.clear();
  });

  window.addEventListener("click", event => {
    if ((!rules.length && !autoGlance) || !event.isTrusted || event.defaultPrevented || event.button !== 0 ||
        event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    const link = event.composedPath().find(node => node instanceof HTMLAnchorElement && node.hasAttribute("href"));
    if (!link || link.hasAttribute("download")) return;
    const target = link.target || document.querySelector("base[target]")?.target || "_self";
    if (target.toLowerCase() !== "_self") return;
    const url = new URL(link.href);
    if (!["http:", "https:"].includes(url.protocol) || url.username || url.password) return;
    if (url.origin === location.origin && url.pathname === location.pathname && url.search === location.search) return;
    const rule = rules.find(candidate => candidate.test(url.href));
    if (!rule?.route && !(autoGlance && url.hostname !== location.hostname)) return;
    event.preventDefault();
    const id = ++nextId;
    pending.set(id, url.href);
    port.postMessage({id, url: url.href});
  });
})();
