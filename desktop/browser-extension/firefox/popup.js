const portInput = document.getElementById("port");
const tokenInput = document.getElementById("token");
const state = document.getElementById("state");
const autoInput = document.getElementById("auto");
const ext = typeof browser !== "undefined" ? browser : chrome;

// Saved as soon as it is ticked: it needs no pairing to mean something.
autoInput.addEventListener("change", () => ext.storage.local.set({ autoCapture: autoInput.checked }));

function render(status) {
  if (!status.reachable) {
    state.className = "bad";
    state.textContent = "The app is not running. Start it and this connects by itself.";
    return;
  }
  if (!status.paired) {
    state.className = "bad";
    state.textContent = "Could not connect by itself. Paste the pairing code from the app's Settings > Browser.";
    return;
  }
  state.className = "ok";
  state.textContent = "Connected on port " + status.port + ".";
}

async function refresh() {
  const stored = await ext.storage.local.get(["port", "token", "autoCapture"]);
  autoInput.checked = stored.autoCapture !== false;
  portInput.value = stored.port || 38621;
  tokenInput.value = stored.token || "";
  const status = await (typeof browser !== "undefined" ? browser : chrome).runtime.sendMessage({ type: "status" });
  render(status || {});
}

document.getElementById("save").addEventListener("click", async () => {
  await (typeof browser !== "undefined" ? browser : chrome).runtime.sendMessage({
    type: "save-config",
    port: Number(portInput.value) || 38621,
    token: tokenInput.value.trim(),
  });
  await refresh();
});

refresh();

// ---- media the page played -----------------------------------------------------------
function formatSize(bytes) {
  if (!bytes) return "";
  const units = ["B", "KB", "MB", "GB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit++;
  }
  return value.toFixed(value < 10 && unit > 0 ? 1 : 0) + " " + units[unit];
}

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function fileName(url) {
  try {
    return decodeURIComponent(new URL(url).pathname.split("/").pop()) || url;
  } catch (error) {
    return url;
  }
}

function mbps(bandwidth) {
  return bandwidth ? ` · ${(bandwidth / 1e6).toFixed(1)} Mbps` : "";
}

let filter = "All";

/**
 * The page's files in one list, like the app's own browser: what the network saw (streams,
 * videos, audio) and what the page shows (pictures, file links, posters), with a picture
 * for each, the qualities a stream offers, and the page itself at its best quality.
 */
async function renderMedia() {
  const [tab] = await ext.tabs.query({ active: true, currentWindow: true });
  if (!tab) return;
  const heard = (await ext.runtime.sendMessage({ type: "page-media", tabId: tab.id })) || [];
  let page = { title: tab.title || "", poster: "", hasVideo: false, items: [] };
  try {
    page = (await ext.tabs.sendMessage(tab.id, { type: "scan-page" }, { frameId: 0 })) || page;
  } catch (error) {}
  const items = heard.slice().reverse().map((m) => ({ ...m, thumb: m.kind === "Stream" ? page.poster : "" }));
  for (const found of page.items) {
    const known = items.find((m) => m.url === found.url);
    if (known) {
      known.thumb = known.thumb || found.thumb;
      known.height = known.height || found.height;
    } else {
      items.push(found);
    }
  }
  const order = ["Stream", "Video", "Audio", "File", "Image"];
  items.sort((a, b) => order.indexOf(a.kind) - order.indexOf(b.kind) || (b.height || 0) - (a.height || 0));

  const chips = document.getElementById("chips");
  chips.replaceChildren();
  const kinds = ["All", ...order.filter((k) => items.some((m) => m.kind === k))];
  if (kinds.length > 2) {
    kinds.forEach((kind) => {
      const count = kind === "All" ? items.length : items.filter((m) => m.kind === kind).length;
      const chip = el("button", "chip" + (filter === kind ? " on" : ""), `${kind} ${count}`);
      chip.addEventListener("click", () => { filter = kind; renderMedia(); });
      chips.appendChild(chip);
    });
  }

  const box = document.getElementById("media");
  const hasVideo = page.hasVideo || items.some((m) => m.kind === "Stream" || m.kind === "Video");
  if (!items.length && !hasVideo) return;
  box.replaceChildren();

  const send = async (button, url, extra) => {
    button.disabled = true;
    const result = await ext.runtime.sendMessage({ type: "queue-link", url, ...extra });
    button.textContent = result && result.ok ? "Sent" : "Failed";
  };

  if (hasVideo && /^https?:/i.test(tab.url || "") && filter === "All") {
    const row = el("div", "media best");
    const thumb = el("div", "thumb play");
    if (page.poster) thumb.style.backgroundImage = `url("${page.poster}")`;
    const info = el("div", "info");
    info.append(el("div", "name", "Best quality from this page"), el("div", "meta", page.title || tab.title || ""));
    const button = el("button", "", "Get");
    button.title = "The app reads the page and offers every quality it has";
    // Opens the app's window with the page's qualities to choose from.
    button.addEventListener("click", () => send(button, tab.url, { referer: tab.url, review: true }));
    row.append(thumb, info, button);
    box.appendChild(row);
  }

  items.filter((m) => filter === "All" || m.kind === filter).forEach((item) => {
    const row = el("div", "media");
    const thumb = el("div", "thumb" + (item.thumb && (item.kind === "Stream" || item.kind === "Video") ? " play" : ""));
    if (item.thumb) thumb.style.backgroundImage = `url("${item.thumb}")`;
    else thumb.textContent = item.kind.toUpperCase().slice(0, 5);
    const info = el("div", "info");
    const name = el("div", "name", item.kind === "Stream" ? page.title || fileName(item.url) : item.name || fileName(item.url));
    name.title = item.url;
    const qualities = item.variants || [];
    const meta = el("div", "meta", [
      item.kind.toUpperCase(),
      formatSize(item.size),
      item.height ? `${item.height}p` : "",
      qualities.length > 1 ? `${qualities.length} qualities` : "",
    ].filter(Boolean).join(" · "));
    info.append(name, meta);
    let pick = null;
    if (qualities.length > 1) {
      pick = el("select");
      qualities.filter((q, i, all) => q.height && all.findIndex((o) => o.height === q.height) === i).forEach((q, i) => {
        const option = el("option", "", (i === 0 ? "Best · " : "") + `${q.height}p${mbps(q.bandwidth)}`);
        option.value = String(q.height);
        pick.appendChild(option);
      });
      info.appendChild(pick);
    }
    const button = el("button", "", "Download");
    button.addEventListener("click", () => {
      const referer = item.page || tab.url || "";
      const height = pick ? Number(pick.value) : 0;
      // A quality picked here is the answer; otherwise the app's window asks.
      send(button, item.url, height ? { referer, height, fileName: page.title || "" } : { referer, review: true });
    });
    row.append(thumb, info, button);
    box.appendChild(row);
  });
}

renderMedia();

// ---- switch the integration off for this site -----------------------------------------
async function setupSite() {
  const [tab] = await ext.tabs.query({ active: true, currentWindow: true });
  let host = "";
  try {
    host = new URL(tab.url).hostname.replace(/^www./, "");
  } catch (error) {}
  if (!host || !/^https?:/i.test(tab.url)) return;
  const stored = await ext.storage.local.get(["excludedSites"]);
  const sites = stored.excludedSites || [];
  document.getElementById("siteName").textContent = host;
  const box = document.getElementById("site");
  box.checked = sites.includes(host);
  document.getElementById("siteRow").hidden = false;
  box.addEventListener("change", async () => {
    const now = (await ext.storage.local.get(["excludedSites"])).excludedSites || [];
    const next = box.checked ? [...new Set([...now, host])] : now.filter((s) => s !== host);
    await ext.storage.local.set({ excludedSites: next });
  });
}
setupSite();
