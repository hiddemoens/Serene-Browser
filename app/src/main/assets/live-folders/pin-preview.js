// Only called from the native-request port on its exact, approved bootstrap page.
const serenePinPreview = (() => {
  const maxBytes = 5 * 1024 * 1024;
  const notionId = /^(?:[a-f0-9]{32}|[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})$/i;

  async function read(url, signal, data) {
    const response = await fetch(url.href, {
      credentials: "same-origin", cache: "no-store", redirect: "error", signal,
      ...(data === undefined ? {} : {
        method: "POST", headers: {"Content-Type": "application/json"}, body: JSON.stringify(data)
      })
    });
    if (!response.ok || !response.body) throw new Error("Could not read preview response");
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let size = 0;
    let body = "";
    try {
      while (true) {
        const {done, value} = await reader.read();
        if (done) return body + decoder.decode();
        size += value.byteLength;
        if (size > maxBytes) throw new Error("Preview response too large");
        body += decoder.decode(value, {stream: true});
      }
    } finally {
      await reader.cancel();
    }
  }

  function collectCalendar() {
    const events = new Map();
    for (const chip of document.querySelectorAll("[data-eventid], [data-eventchip]")) {
      const id = chip.getAttribute("data-eventid") || chip.getAttribute("data-eventchip");
      if (!/^[\w-]{1,200}$/.test(id || "")) continue;
      const label = chip.getAttribute("aria-label") || chip.querySelector("[aria-label]")?.getAttribute("aria-label");
      const text = chip.innerText?.trim().split(/\n+/).map(line => line.trim()).filter(Boolean) || [];
      const title = text.length > 1 ? text.slice(1).join(" ") : (label || text[0] || "");
      if (!title || !chip.getClientRects().length) continue;
      events.set(id, {id, title: title.slice(0, 300), detail: text.length > 1 ? text[0].slice(0, 150) : ""});
      if (events.size === 5) break;
    }
    return [...events.values()];
  }

  async function calendarAgenda(signal) {
    for (let attempt = 0; attempt < 30; attempt++) {
      if (signal.aborted) throw signal.reason;
      const events = collectCalendar();
      if (events.length) return JSON.stringify(events);
      const main = document.querySelector("[role=main], main");
      if (main && /\bno (?:upcoming )?events\b/i.test(main.innerText)) return "[]";
      if (attempt < 29) await new Promise(resolve => setTimeout(resolve, 400));
    }
    throw new Error("Calendar did not render a readable schedule");
  }

  return async (provider, address, signal) => {
    const url = new URL(address);
    if (url.protocol !== "https:" || url.origin !== location.origin ||
        url.username || url.password || url.search || url.hash) throw new Error("Invalid preview origin");
    const path = url.pathname;
    switch (provider) {
      case "GITHUB":
        if (url.host === "github.com" && /^\/[\w.-]+\/[\w.-]+\/pull\/[1-9]\d{0,9}\/checks$/.test(path))
          return read(url, signal);
        break;
      case "GMAIL":
        if (url.host === "mail.google.com" && /^\/mail\/u\/\d{1,3}\/feed\/atom\/%5Esq_ig_i_personal$/.test(path))
          return read(url, signal);
        break;
      case "CALENDAR":
        if (url.host === "calendar.google.com" && /^\/calendar\/u\/\d{1,3}\/r\/agenda$/.test(path) &&
            location.pathname === path) return calendarAgenda(signal);
        break;
      case "FIGMA":
        if (url.host === "www.figma.com" && path === "/api/recent_files") return read(url, signal);
        break;
      case "NOTION":
        if (url.host === "app.notion.com" && path === "/api/v3/") {
          const records = JSON.parse(await read(new URL("loadUserContent", url), signal, {})).recordMap;
          const spaces = records?.space || {};
          const views = Object.values(records?.space_view || {});
          const sidebar = views.map(record => record?.value?.value?.space_id || record?.value?.space_id)
            .filter(id => Object.hasOwn(spaces, id));
          const spaceId = [...sidebar, ...Object.keys(spaces)].find(id => notionId.test(id));
          if (!spaceId) throw new Error("No Notion workspace");
          return read(new URL("getRecentPageVisits", url), signal, {spaceId});
        }
        break;
    }
    throw new Error("Unsupported pin preview request");
  };
})();
