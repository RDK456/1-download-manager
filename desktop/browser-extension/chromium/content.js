/**
 * Turns download clicks into hand-offs to 1 download manager.
 *
 * Only intercepts a click when the app is actually reachable and paired, so the
 * browser keeps its normal behaviour whenever the app is closed. That matters: a
 * silently broken download button would be worse than no integration at all.
 */

const MEDIA_EXTENSIONS = [
  ".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v", ".flv", ".mp3", ".m4a",
  ".flac", ".wav", ".opus", ".aac", ".zip", ".rar", ".7z", ".tar", ".gz",
  ".iso", ".apk", ".exe", ".msi", ".torrent", ".dmg", ".pkg", ".deb", ".rpm", ".appimage",
  ".msix", ".appx", ".jar", ".img", ".bin", ".cab", ".xz", ".bz2", ".zst", ".tgz", ".001",
  ".mpg", ".mpeg", ".wmv", ".3gp", ".ogg", ".ogv", ".wma",
];

let appAvailable = false;
// Hosts the user switched the integration off for (popup > "Not on this site").
let siteExcluded = false;
const api = typeof browser !== "undefined" ? browser : chrome;

function hostExcluded(list) {
  const host = location.hostname.replace(/^www./, "");
  return (list || []).some((site) => host === site || host.endsWith("." + site));
}
api.storage.local.get(["excludedSites"]).then((stored) => {
  siteExcluded = hostExcluded(stored.excludedSites);
  if (siteExcluded) placeButtons();
}).catch(() => {});
api.storage.onChanged.addListener((changes) => {
  if (changes.excludedSites) {
    siteExcluded = hostExcluded(changes.excludedSites.newValue);
    placeButtons();
  }
});

function looksLikeFile(href) {
  if (!href) return false;
  let path = href;
  try {
    path = new URL(href, location.href).pathname;
  } catch (error) {
    return false;
  }
  const lower = path.toLowerCase();
  if (lower.endsWith(".torrent")) return true;
  return MEDIA_EXTENSIONS.some((ext) => lower.endsWith(ext));
}

function isYoutube() {
  const host = location.hostname.replace(/^www\./, "");
  return host === "youtu.be" || host === "youtube.com" || host.endsWith("youtube.com");
}

function isDownloadLink(anchor) {
  if (!anchor) return false;
  // The author already said so.
  if (anchor.hasAttribute("download")) return true;
  if (anchor.dataset.dlm === "skip") return false;
  // A magnet is a download by definition; a page address (YouTube included) is not.
  if ((anchor.getAttribute("href") || "").toLowerCase().startsWith("magnet:")) return true;
  return looksLikeFile(anchor.href);
}

function notify(text) {
  const existing = document.getElementById("dlm-toast");
  if (existing) existing.remove();
  const toast = document.createElement("div");
  toast.id = "dlm-toast";
  toast.textContent = text;
  Object.assign(toast.style, {
    position: "fixed",
    right: "16px",
    bottom: "16px",
    zIndex: "2147483647",
    padding: "10px 14px",
    borderRadius: "8px",
    background: "#12171A",
    color: "#E6EDEE",
    font: "13px system-ui, sans-serif",
    boxShadow: "0 6px 20px rgba(0,0,0,0.4)",
  });
  document.body.appendChild(toast);
  setTimeout(() => toast.remove(), 2600);
}

/** Asks the app to take a link; false (never a throw) when it could not, so the caller can fall back. */
async function sendLink(url, extra) {
  try {
    const result = await chrome.runtime.sendMessage({
      type: "queue-link",
      url: url,
      referer: location.href,
      review: true, // the app shows its Add Download window before anything is queued
      ...extra,
    });
    return result || { ok: false, reason: "not connected" };
  } catch (error) {
    // The extension was reloaded under this page, or its worker could not be reached.
    return { ok: false, reason: "extension restarted - reload the page" };
  }
}

async function handOff(url, fileName) {
  const result = await sendLink(url, { fileName: fileName || "" });
  notify(result.ok ? "Opened in 1 download manager" : "1 download manager: " + (result.reason || "not connected"));
  return result.ok;
}

// The one anchor whose click is being replayed for the browser to handle after a failed hand-off.
let replaying = null;

document.addEventListener(
  "click",
  (event) => {
    if (event.defaultPrevented || event.button !== 0) return;
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    if (siteExcluded) return;

    // composedPath sees through shadow DOM, where event.target is only the shadow host.
    const path = event.composedPath ? event.composedPath() : [event.target];
    const anchor = path.find((node) => node instanceof Element && node.matches("a[href]")) || null;
    if (!anchor || anchor === replaying) return;
    if (!isDownloadLink(anchor)) return;
    // A magnet handed to the browser is a torrent we can take over.
    const href = anchor.getAttribute("href") || "";
    const isMagnet = href.toLowerCase().startsWith("magnet:");

    if (!isMagnet && !appAvailable) {
      // The app is closed: let the browser handle the download as usual.
      return;
    }

    event.preventDefault();
    event.stopPropagation();
    const name = anchor.getAttribute("download") || "";
    handOff(anchor.href, name).then((ok) => {
      if (ok) return;
      // Never leave a dead link: give the click back to the browser.
      replaying = anchor;
      anchor.click();
      replaying = null;
    });
  },
  true
);

// ---- the video button, IDM-style ------------------------------------------------------
//
// A small "Download" key pinned to the top-right corner of every video player on the
// page - YouTube's player, or any <video> big enough to be the point of the page. It
// opens the app's Add Download window for that video, where the format is picked and the download confirmed.
//
// Drawn in a shadow root on an overlay at the top of the page, so no site's CSS can
// restyle it and it never changes the page's own layout. It follows the player as the
// page scrolls and resizes, and only exists while the app is running and paired.

let overlayHost = null;
const buttons = new Map(); // player element -> button wrapper

function overlayRoot() {
  if (overlayHost && overlayHost.isConnected) return overlayHost.shadowRoot;
  overlayHost = document.createElement("dlm-overlay");
  Object.assign(overlayHost.style, { position: "fixed", inset: "0", pointerEvents: "none", zIndex: "2147483646" });
  const root = overlayHost.attachShadow({ mode: "open" });
  const style = document.createElement("style");
  style.textContent = `
    .dlm { position: fixed; pointer-events: auto; font: 600 12px/1 system-ui, sans-serif; }
    .key { display: flex; align-items: center; gap: 6px; padding: 7px 10px; border-radius: 6px;
      border: 1px solid #000; background: #C6F135; color: #0F0F0D; cursor: pointer;
      box-shadow: 0 3px 0 #5E7314; opacity: .88; transition: opacity .15s, transform .05s; }
    .key:hover { opacity: 1; }
    .key:active { transform: translateY(3px); box-shadow: none; }
  `;
  root.appendChild(style);
  document.documentElement.appendChild(overlayHost);
  return root;
}

/** What to hand the app for this player: the page for YouTube, else the file if it is a real URL. */
function linkFor(player) {
  if (isYoutube()) return location.href;
  const video = player.tagName === "VIDEO" ? player : player.querySelector("video");
  const src = video && (video.currentSrc || video.src);
  return src && /^https?:/i.test(src) ? src : location.href;
}

function players() {
  if (isYoutube()) {
    return Array.from(document.querySelectorAll("#movie_player, #shorts-player")).filter((p) => p.offsetWidth > 0);
  }
  return Array.from(document.querySelectorAll("video")).filter((v) => {
    const r = v.getBoundingClientRect();
    return r.width >= 240 && r.height >= 135;
  });
}

function buttonFor(player) {
  const root = overlayRoot();
  const wrap = document.createElement("div");
  wrap.className = "dlm";
  const key = document.createElement("div");
  key.className = "key";
  key.title = "Download with 1 download manager";
  // Built with DOM calls, never innerHTML: YouTube enforces Trusted Types, and a string
  // assigned to innerHTML there throws and the button never appears.
  key.append(downloadIcon(), Object.assign(document.createElement("span"), { textContent: "Download" }));
  key.addEventListener("click", async (event) => {
    event.stopPropagation();
    // Opens the app's Add Download window for this video; nothing is queued until it is confirmed there.
    const result = await sendLink(linkFor(player), {});
    notify(result && result.ok
      ? "Opened in 1 download manager"
      : "1 download manager: " + ((result && result.reason) || "not connected"));
  });
  wrap.appendChild(key);
  root.appendChild(wrap);
  return wrap;
}

function placeButtons() {
  // A small frame is usually an ad or a widget; an embedded player is big enough to be the point.
  const tooSmallFrame = window !== window.top && (innerWidth < 400 || innerHeight < 225);
  if (!appAvailable || siteExcluded || tooSmallFrame) {
    buttons.forEach((wrap) => wrap.remove());
    buttons.clear();
    return;
  }
  const current = new Set(players());
  buttons.forEach((wrap, player) => {
    if (!current.has(player) || !player.isConnected) {
      wrap.remove();
      buttons.delete(player);
    }
  });
  // YouTube's top bar is fixed over the page: once scrolled, the player's top edge is
  // under it, so the key is kept below the bar rather than on top of the search box.
  const header = isYoutube()
    ? (document.querySelector("#masthead-container")?.getBoundingClientRect().bottom || 0)
    : 0;
  current.forEach((player) => {
    const wrap = buttons.get(player) || buttons.set(player, buttonFor(player)).get(player);
    const r = player.getBoundingClientRect();
    const top = Math.max(r.top, header) + 12;
    const visible = r.bottom > top + 48 && r.top < innerHeight - 40 && r.width > 0;
    wrap.style.display = visible && !document.fullscreenElement ? "block" : "none";
    // Inside the player's top-right corner.
    wrap.style.top = top + "px";
    wrap.style.left = Math.max(8, r.right - 118) + "px";
  });
}

addEventListener("scroll", placeButtons, { passive: true });
addEventListener("resize", placeButtons);
// YouTube swaps videos without reloading the page; the button stays and links to the
// new one, since it reads the address only when clicked.
document.addEventListener("yt-navigate-finish", placeButtons);
setInterval(placeButtons, 700);

function probeApp() {
  chrome.runtime
    .sendMessage({ type: "status" })
    .then((status) => {
      appAvailable = Boolean(status && status.paired && status.reachable);
      placeButtons();
    })
    .catch(() => {
      appAvailable = false;
    });
}

probeApp();
setInterval(probeApp, 4000);

// A short confirmation for the right-click "Download with 1DM".
// Every link inside the current selection: the menu only receives the selected *text*,
// which for a list of link names has no addresses in it.
function selectedLinks() {
  const selection = window.getSelection();
  const found = new Set();
  for (let i = 0; selection && i < selection.rangeCount; i++) {
    const range = selection.getRangeAt(i);
    const node = range.commonAncestorContainer;
    const root = node.nodeType === 1 ? node : node.parentElement;
    if (!root) continue;
    const own = root.closest("a[href]");
    if (own) found.add(own.href);
    root.querySelectorAll("a[href]").forEach((a) => {
      if (range.intersectsNode(a)) found.add(a.href);
    });
  }
  return [...found].filter((href) => /^(https?:|magnet:)/i.test(href));
}

chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
  if (message && message.type === "selected-links") {
    sendResponse(selectedLinks());
    return false;
  }
  if (message && message.type === "dlm-toast") notify(message.text);
  // The popup's file list: only the top page answers, so frames do not race it.
  if (message && message.type === "scan-page" && window === window.top) {
    sendResponse(scanPage());
    return false;
  }
});

/**
 * What the page itself shows, beside what the network saw: its title and picture, video
 * posters and sources, pictures at full size (largest srcset entry), and links to files.
 */
function scanPage() {
  const seen = new Set();
  const items = [];
  const abs = (u) => { try { return new URL(u, location.href).href; } catch (e) { return ""; } };
  const add = (url, kind, name, thumb, height) => {
    url = abs(url);
    if (!/^https?:/i.test(url) || seen.has(url) || items.length >= 150) return;
    seen.add(url);
    items.push({ url, kind, name: (name || "").trim().slice(0, 120), thumb: thumb ? abs(thumb) : "", height: height || 0 });
  };
  const meta = (p) => (document.querySelector(`meta[property="${p}"],meta[name="${p}"]`) || {}).content || "";
  const poster = abs(meta("og:image") || meta("twitter:image") || "");
  const biggest = (img) => {
    let best = img.currentSrc || img.src, width = 0;
    (img.srcset || "").split(",").forEach((part) => {
      const [src, w] = part.trim().split(/\s+/);
      const n = parseInt(w) || 0;
      if (src && n > width) { width = n; best = src; }
    });
    return best;
  };
  document.querySelectorAll("video").forEach((v) => {
    const sources = [v.currentSrc, v.src, ...[...v.querySelectorAll("source")].map((s) => s.src)];
    sources.forEach((src) => { if (src && !src.startsWith("blob:")) add(src, "Video", document.title, v.poster || poster, v.videoHeight); });
  });
  document.querySelectorAll("audio").forEach((a) => {
    [a.currentSrc, a.src].forEach((src) => { if (src && !src.startsWith("blob:")) add(src, "Audio", document.title, poster, 0); });
  });
  const ogVideo = meta("og:video:secure_url") || meta("og:video:url") || meta("og:video");
  if (ogVideo) add(ogVideo, "Video", meta("og:title") || document.title, poster, 0);
  document.querySelectorAll("img").forEach((img) => {
    if (img.naturalWidth >= 200 && img.naturalHeight >= 200) {
      const src = biggest(img);
      add(src, "Image", img.alt, src, img.naturalHeight);
    }
  });
  document.querySelectorAll("a[href]").forEach((a) => {
    if (looksLikeFile(a.href)) add(a.href, "File", a.textContent, "", 0);
  });
  return { title: document.title, poster, hasVideo: document.querySelector("video") !== null, items };
}

/** The download arrow as SVG elements, Trusted-Types safe. */
function downloadIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  for (const [k, v] of Object.entries({ width: "14", height: "14", viewBox: "0 0 24 24", fill: "none", stroke: "currentColor", "stroke-width": "2.6", "stroke-linecap": "round", "stroke-linejoin": "round" })) {
    svg.setAttribute(k, v);
  }
  for (const d of ["M12 4v11", "m7 10 5 5 5-5", "M5 20h14"]) {
    const path = document.createElementNS(ns, "path");
    path.setAttribute("d", d);
    svg.appendChild(path);
  }
  return svg;
}
