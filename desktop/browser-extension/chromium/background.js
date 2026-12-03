/**
 * Sends links to 1 download manager.
 *
 * The app listens on loopback only and requires a per-install token, so the
 * extension stores that token once and attaches it to every request. Nothing is
 * sent anywhere else: there is no remote server in this path.
 */

const DEFAULT_PORT = 38621;

async function getConfig() {
  const stored = await chrome.storage.local.get(["port", "token"]);
  return {
    port: stored.port || DEFAULT_PORT,
    token: stored.token || "",
  };
}

async function isAppReachable(port) {
  try {
    const response = await fetch(`http://127.0.0.1:${port}/ping`, {
      method: "GET",
      cache: "no-store",
    });
    return response.ok;
  } catch (error) {
    return false;
  }
}

/**
 * Queues one link.
 *
 * Returns a short status string rather than throwing, because every caller is a
 * click handler that has nothing useful to do with an exception.
 */
/**
 * Asks the app for its pairing code, so nothing has to be copied across by hand.
 * The app hands it only to a browser extension, never to a web page.
 */
async function pairWithApp(port) {
  try {
    const response = await fetch(`http://127.0.0.1:${port}/pair`, {
      method: "POST",
      headers: { "X-DLM-Pair": "1" },
    });
    if (!response.ok) return "";
    const data = await response.json();
    if (!data.token) return "";
    await (typeof browser !== "undefined" ? browser : chrome).storage.local.set({ token: data.token });
    return data.token;
  } catch (error) {
    return "";
  }
}

// ---- starting the app when it is closed ---------------------------------------------
//
// An extension cannot run a program. Opening the app's own "onedm:" address asks Windows
// to start it (the browser asks the user the first time). Downloads arriving together
// share one attempt, and after a failed one it is not tried again for a while, so a PC
// without the app does not get a new tab for every download.
const WAKE_ADDRESS = "onedm://open";
const WAKE_TIMEOUT_MS = 40000;
const WAKE_COOLDOWN_MS = 5 * 60 * 1000;
let waking = null;
let wakeFailedAt = 0;

function wakeApp(port) {
  if (waking) return waking;
  if (Date.now() - wakeFailedAt < WAKE_COOLDOWN_MS) return Promise.resolve(false);
  waking = (async () => {
    const tabs = (typeof browser !== "undefined" ? browser : chrome).tabs;
    let tab;
    try {
      tab = await tabs.create({ url: WAKE_ADDRESS, active: true });
    } catch (error) {
      return false;
    }
    const deadline = Date.now() + WAKE_TIMEOUT_MS;
    let up = false;
    while (!up && Date.now() < deadline) {
      await new Promise((done) => setTimeout(done, 700));
      // Any extension call keeps the background worker alive through the wait.
      (typeof browser !== "undefined" ? browser : chrome).runtime.getPlatformInfo?.();
      up = await isAppReachable(port);
    }
    try { await tabs.remove(tab.id); } catch (error) {}
    // A moment more for the window, so the Add Download dialog has somewhere to open.
    if (up) await new Promise((done) => setTimeout(done, 1500));
    return up;
  })().then((up) => {
    if (!up) wakeFailedAt = Date.now();
    waking = null;
    return up;
  });
  return waking;
}

async function sendToApp(url, options = {}) {
  if (!url) {
    return { ok: false, reason: "no link" };
  }
  const config = await getConfig();
  const port = config.port;
  // Closed app: start it first, then carry on as usual.
  if (!(await isAppReachable(port))) await wakeApp(port);
  let token = config.token || (await pairWithApp(port));
  if (!token) {
    return { ok: false, reason: "app not running" };
  }
  const body = JSON.stringify({
    url: url,
    referer: options.referer || "",
    fileName: options.fileName || "",
    cookies: options.cookies || "",
    review: Boolean(options.review),
    // A quality picked on the page's video button: the app queues it without asking.
    audioOnly: Boolean(options.audioOnly),
    height: options.height || undefined,
  });
  const post = (code) =>
    fetch(`http://127.0.0.1:${port}/queue`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-DLM-Token": code },
      body: body,
    });
  try {
    let response = await post(token);
    if (response.status === 403) {
      // The app's code changed (reinstalled, or reset): pair again once and retry.
      const fresh = await pairWithApp(port);
      if (fresh) response = await post(fresh);
    }
    if (response.status === 403) {
      return { ok: false, reason: "pairing refused" };
    }
    if (!response.ok) {
      return { ok: false, reason: `app said ${response.status}` };
    }
    return { ok: true };
  } catch (error) {
    return { ok: false, reason: "app not running" };
  }
}

// The page asks for the current tab's links, and for any link to be queued.
chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
  if (message.type === "queue-link") {
    // Signed-in downloads need the site's cookies, which only this side can read.
    (/^https?:/i.test(message.url || "") ? cookieHeaderFor(message.url) : Promise.resolve("")).then((cookies) => sendToApp(message.url, {
      referer: message.referer,
      fileName: message.fileName,
      cookies,
      review: message.review,
      audioOnly: message.audioOnly,
      height: message.height,
    })).then(
      sendResponse
    );
    return true; // keep the channel open for the async reply
  }
  if (message.type === "status") {
    getConfig().then(async (config) => {
      const reachable = await isAppReachable(config.port);
      const token = config.token || (reachable ? await pairWithApp(config.port) : "");
      sendResponse({ port: config.port, paired: Boolean(token), reachable });
    });
    return true;
  }
  if (message.type === "save-config") {
    chrome.storage.local.set({ port: message.port, token: message.token }, () => {
      sendResponse({ saved: true });
    });
    return true;
  }
  return false;
});

// Allow the page to ask us to queue a link it discovered.
chrome.runtime.onMessageExternal?.addListener?.(() => false);

// ---- every download the browser starts --------------------------------------------
//
// Link clicks are caught by content.js, but most downloads are not a plain link to a
// file: a button, a redirect, a script, a "download.php?id=" address. The downloads API
// sees all of them. Each is offered to the app first, and the browser's own copy is
// cancelled only once the app has accepted it - so with the app closed, unpaired or
// refusing, the browser downloads it as usual and nothing is lost.
const downloadsApi = typeof browser !== "undefined" ? browser : chrome;

async function cookieHeaderFor(url) {
  try {
    const cookies = await downloadsApi.cookies.getAll({ url });
    return cookies.map((c) => `${c.name}=${c.value}`).join("; ");
  } catch (error) {
    return "";
  }
}

/** True when the address belongs to a site the user switched the integration off for. */
function siteIsExcluded(address, sites) {
  let host = "";
  try {
    host = new URL(address).hostname.replace(/^www./, "");
  } catch (error) {
    return false;
  }
  return (sites || []).some((site) => host === site || host.endsWith("." + site));
}

// ---- decide at the response, before the browser's download exists --------------------
//
// The response headers say "this is a file" (Content-Disposition: attachment, or a binary type)
// before the browser turns the response into a download item. The hand-off to the app starts
// here, so by the time downloads.onCreated fires the app already has the link. Firefox can
// block the response outright, so its download never starts at all; Chromium (MV3) cannot,
// and cancels the item the moment the app has answered.
const handledResponses = new Map(); // response url -> Promise of the app's answer

function headerOf(details, name) {
  const found = (details.responseHeaders || []).find((h) => h.name.toLowerCase() === name);
  return found ? found.value || "" : "";
}

const FILE_TYPE = /^application\/(octet-stream|zip|x-zip|x-7z|x-rar|vnd\.rar|gzip|x-gzip|x-tar|x-bzip2?|x-xz|vnd\.android\.package-archive|x-msdownload|x-msi|x-iso9660-image|x-bittorrent|x-apple-diskimage|x-debian-package|x-rpm|java-archive)/i;

function isFileResponse(details) {
  if (details.method !== "GET" || details.statusCode < 200 || details.statusCode > 299) return false;
  if (details.type !== "main_frame" && details.type !== "sub_frame") return false;
  if (/attachment/i.test(headerOf(details, "content-disposition"))) return true;
  return FILE_TYPE.test(headerOf(details, "content-type"));
}

async function offerResponse(details) {
  const { autoCapture, excludedSites } = await downloadsApi.storage.local.get(["autoCapture", "excludedSites"]);
  const page = details.originUrl || details.documentUrl || "";
  if (autoCapture === false || siteIsExcluded(page, excludedSites) || siteIsExcluded(details.url, excludedSites)) {
    return { ok: false, reason: "excluded" };
  }
  const disposition = headerOf(details, "content-disposition");
  const named = /filename\*?=(?:UTF-8'')?"?([^";]+)/i.exec(disposition);
  let fileName = "";
  try { fileName = named ? decodeURIComponent(named[1].trim()) : ""; } catch (error) {}
  return sendToApp(details.url, {
    referer: page,
    fileName,
    cookies: await cookieHeaderFor(details.url),
    review: true,
  });
}

function offerOnce(details) {
  const known = handledResponses.get(details.url);
  if (known) return known;
  const answer = offerResponse(details);
  handledResponses.set(details.url, answer);
  setTimeout(() => handledResponses.delete(details.url), 30000);
  return answer;
}

const canBlock = typeof browser !== "undefined"; // Firefox keeps blocking webRequest in MV3
downloadsApi.webRequest.onHeadersReceived.addListener(
  (details) => {
    if (!isFileResponse(details)) return undefined;
    const answer = offerOnce(details);
    // Blocking: cancel the response once the app has taken it; otherwise let it through.
    return canBlock ? answer.then((r) => (r.ok ? { cancel: true } : {})) : undefined;
  },
  { urls: ["http://*/*", "https://*/*"] },
  canBlock ? ["responseHeaders", "blocking"] : ["responseHeaders"]
);

// The browser's download bubble is hidden while a download is being handed over, so the
// copy that is about to be cancelled never flashes up. (Chromium only; needs "downloads.ui".)
// Shown again when nothing is in flight, and on every worker start in case it was cut short.
let handing = 0;
function browserDownloadUi(enabled) {
  try { Promise.resolve(downloadsApi.downloads.setUiOptions?.({ enabled })).catch(() => {}); } catch (error) {}
}
browserDownloadUi(true);
async function whileHidingBrowserUi(work) {
  handing++;
  browserDownloadUi(false);
  try {
    return await work();
  } finally {
    setTimeout(() => { if (--handing === 0) browserDownloadUi(true); }, 1500);
  }
}

downloadsApi.downloads.onCreated.addListener(async (item) => {
  const url = item.finalUrl || item.url || "";
  // blob:, data: and file: exist only inside this browser; the app cannot fetch them.
  if (item.byExtensionId || !/^https?:/i.test(url)) return;
  // Hold the browser's copy at once, as AB Download Manager does: otherwise a small file
  // finishes while the app is still answering and gets saved twice, or not handed over.
  // Everything below that decides "not ours" must let it go again.
  const hold = downloadsApi.downloads.pause(item.id).catch(() => {});
  return whileHidingBrowserUi(() => handOver(item, url, hold));
});

async function handOver(item, url, hold) {
  const release = async () => {
    await hold;
    try { await downloadsApi.downloads.resume(item.id); } catch (error) {}
  };
  const { autoCapture, excludedSites } = await downloadsApi.storage.local.get(["autoCapture", "excludedSites"]);
  if (autoCapture === false || siteIsExcluded(item.referrer, excludedSites) || siteIsExcluded(url, excludedSites)) {
    return release();
  }
  const name = (item.filename || "").split(/[\/]/).pop();
  // Already offered at the response (above): wait for that answer instead of asking twice.
  const earlier = handledResponses.get(url) || handledResponses.get(item.url);
  const result = earlier
    ? await earlier
    : await sendToApp(url, {
        referer: item.referrer || "",
        fileName: name,
        cookies: await cookieHeaderFor(url),
        review: true, // shown in the Add Download window; the browser's copy is cancelled once it is up
      });
  if (!result.ok) return release(); // app closed or refused: the browser carries on as usual
  await hold;
  await dropBrowserCopy(item.id);
}

// Removes the browser's own copy so only the app's remains: cancelled, any file it already
// finished deleted, and the entry erased - each step on its own, so one failing (a small
// file that completed before the cancel) cannot leave a "Canceled" row or a duplicate file.
const handedOver = new Set();
async function dropBrowserCopy(id) {
  handedOver.add(id);
  try { await downloadsApi.downloads.cancel(id); } catch (error) {}
  try {
    const [found] = await downloadsApi.downloads.search({ id });
    if (found && found.state === "complete" && found.exists) await downloadsApi.downloads.removeFile(id);
  } catch (error) {}
  try { await downloadsApi.downloads.erase({ id }); } catch (error) {}
}
// The cancel can land after the first erase; once the item settles, erase it again.
downloadsApi.downloads.onChanged.addListener((delta) => {
  if (handedOver.has(delta.id) && delta.state && delta.state.current !== "in_progress") {
    handedOver.delete(delta.id);
    downloadsApi.downloads.erase({ id: delta.id }).catch(() => {});
  }
});

// ---- right-click "Download with 1DM" ------------------------------------------------
//
// On a link, an image, a video or audio element, or selected text containing a link.
// Sent whatever the "catch every download" switch says: choosing it is the user asking.
const menuApi = typeof browser !== "undefined" ? browser : chrome;
const menus = menuApi.menus || menuApi.contextMenus;

menuApi.runtime.onInstalled.addListener(async () => {
  await menus.removeAll();
  menus.create({
    id: "dlm-download",
    title: "Download with 1DM",
    contexts: ["link", "image", "video", "audio"],
  });
  menus.create({
    id: "dlm-download-selection",
    title: "Download selected links with 1DM",
    contexts: ["selection"],
  });
});

function firstLinkIn(text) {
  const match = (text || "").match(/(magnet:\?\S+|https?:\/\/\S+)/i);
  return match ? match[1] : "";
}

menus.onClicked.addListener(async (info, tab) => {
  let urls = [];
  if (info.menuItemId === "dlm-download-selection") {
    // Every link in the selection, read from the page; the selected text alone has none.
    try {
      urls = (await menuApi.tabs.sendMessage(tab.id, { type: "selected-links" }, { frameId: info.frameId || 0 })) || [];
    } catch (error) {}
    if (!urls.length) urls = [firstLinkIn(info.selectionText)].filter(Boolean);
  } else {
    urls = [info.linkUrl || info.srcUrl || ""].filter(Boolean);
  }
  if (!urls.length) return;
  // Several arrive at the app one after another and gather in its link grabber.
  let result = { ok: true };
  for (const url of urls) {
    const sent = await sendToApp(url, {
      referer: info.pageUrl || "",
      review: true, // chosen from the menu: show the Add Download window
      cookies: /^https?:/i.test(url) ? await cookieHeaderFor(url) : "",
    });
    if (!sent.ok) { result = sent; break; }
  }
  const text = result.ok
    ? urls.length > 1 ? `Sent ${urls.length} links to 1 download manager` : "Sent to 1 download manager"
    : "1 download manager: " + (result.reason || "not connected");
  if (tab && tab.id !== undefined) {
    menuApi.tabs.sendMessage(tab.id, { type: "dlm-toast", text }).catch(() => {});
  }
});

// Pairs as soon as the extension is installed or the browser starts, if the app is up.
async function pairIfNeeded() {
  const config = await getConfig();
  if (!config.token) await pairWithApp(config.port);
}
(typeof browser !== "undefined" ? browser : chrome).runtime.onInstalled.addListener(pairIfNeeded);
(typeof browser !== "undefined" ? browser : chrome).runtime.onStartup.addListener(pairIfNeeded);

// ---- media on the page, AB Download Manager-style ----------------------------------
//
// Watches the page's own responses for video, audio and streaming playlists (HLS .m3u8,
// DASH .mpd) and lists them per tab, with a count on the toolbar icon. The popup offers
// each one to the app. It reads only response headers the browser already received - no
// extra requests, nothing sent anywhere until the user picks an item. YouTube's internal
// segments are skipped: the button on the player handles YouTube properly.
const mediaApi = typeof browser !== "undefined" ? browser : chrome;
const tabMedia = new Map(); // tabId -> [{ url, kind, size }]
// The worker is stopped after ~30s idle and its memory goes with it, so the list is mirrored
// into session storage (cleared when the browser closes) and reloaded on wake-up.
const mediaStore = mediaApi.storage.session;
const mediaReady = (mediaStore ? mediaStore.get("media") : Promise.resolve({}))
  .then((stored) => {
    for (const [id, list] of Object.entries((stored && stored.media) || {})) {
      if (!tabMedia.has(Number(id))) tabMedia.set(Number(id), list);
    }
  })
  .catch(() => {});
function saveMedia() {
  try {
    const done = mediaStore && mediaStore.set({ media: Object.fromEntries(tabMedia) });
    if (done && done.catch) done.catch(() => {});
  } catch (error) {}
}
const MEDIA_TYPE = /^(video|audio)\/|mpegurl|dash\+xml/i;
const MEDIA_PATH = /\.(m3u8|mpd|mp4|m4v|webm|mkv|mov|mp3|m4a|aac|flac|ogg|oga|opus|wav)$/i;
const STREAM = /mpegurl|dash\+xml|\.m3u8$|\.mpd$/i;

function responseHeader(details, name) {
  const found = (details.responseHeaders || []).find((h) => h.name.toLowerCase() === name);
  return found ? found.value || "" : "";
}

function updateBadge(tabId) {
  const count = (tabMedia.get(tabId) || []).length;
  mediaApi.action.setBadgeText({ tabId, text: count ? String(count) : "" }).catch?.(() => {});
  mediaApi.action.setBadgeBackgroundColor({ tabId, color: "#C6F135" }).catch?.(() => {});
}

mediaApi.webRequest.onResponseStarted.addListener(
  async (details) => {
    await mediaReady;
    if (details.tabId < 0 || !/^https?:/i.test(details.url)) return;
    let url;
    try {
      url = new URL(details.url);
    } catch (error) {
      return;
    }
    if (url.hostname.endsWith("googlevideo.com")) return;
    const type = responseHeader(details, "content-type");
    if (!MEDIA_TYPE.test(type) && !MEDIA_PATH.test(url.pathname)) return;
    const stream = STREAM.test(type) || STREAM.test(url.pathname);
    // A byte range names the whole file's size after the slash; prefer that.
    const range = responseHeader(details, "content-range").split("/")[1];
    const size = Number(range) || Number(responseHeader(details, "content-length")) || 0;
    // Tiny files are previews, beeps and ad blips rather than the thing being watched.
    if (!stream && size > 0 && size < 512 * 1024) return;
    const list = tabMedia.get(details.tabId) || [];
    if (list.some((m) => m.url === details.url)) return;
    // A single quality of a playlist already listed through its master is not a new video.
    if (list.some((m) => (m.children || []).includes(details.url))) return;
    const kind = stream ? "Stream" : /^audio\//i.test(type) || /\.(mp3|m4a|aac|flac|ogg|oga|opus|wav)$/i.test(url.pathname) ? "Audio" : "Video";
    const item = { url: details.url, kind, size, page: details.documentUrl || details.initiator || "" };
    list.push(item);
    tabMedia.set(details.tabId, list.slice(-50));
    saveMedia();
    updateBadge(details.tabId);
    if (kind === "Stream" && /mpegurl|\.m3u8$/i.test(type + " " + url.pathname)) readQualities(details.tabId, item);
  },
  { urls: ["<all_urls>"], types: ["media", "xmlhttprequest", "other"] },
  ["responseHeaders"]
);

/**
 * Reads an HLS master playlist for its qualities, best first, and drops the single-quality
 * playlists it names from the list: one row per video, downloaded at the best quality.
 */
async function readQualities(tabId, item) {
  let text = "";
  try {
    const response = await fetch(item.url, { credentials: "include", cache: "force-cache" });
    if (!response.ok) return;
    text = (await response.text()).slice(0, 512 * 1024);
  } catch (error) {
    return;
  }
  if (!text.startsWith("#EXTM3U") || !text.includes("#EXT-X-STREAM-INF")) return;
  const lines = text.split(/\r?\n/).map((l) => l.trim());
  const variants = [];
  lines.forEach((line, i) => {
    if (!line.startsWith("#EXT-X-STREAM-INF:")) return;
    const next = lines.slice(i + 1).find((l) => l && !l.startsWith("#"));
    if (!next) return;
    const height = Number((/RESOLUTION=\d+x(\d+)/.exec(line) || [])[1]) || 0;
    const bandwidth = Number((/(?:^|[:,])BANDWIDTH=(\d+)/.exec(line) || [])[1]) || 0;
    let url = next;
    try { url = new URL(next, item.url).href; } catch (error) {}
    variants.push({ url, height, bandwidth });
  });
  variants.sort((a, b) => b.height - a.height || b.bandwidth - a.bandwidth);
  item.variants = variants.map(({ height, bandwidth }) => ({ height, bandwidth }));
  item.children = variants.map((v) => v.url);
  item.height = variants.length ? variants[0].height : 0;
  const list = (tabMedia.get(tabId) || []).filter((m) => m === item || !item.children.includes(m.url));
  tabMedia.set(tabId, list);
  saveMedia();
  updateBadge(tabId);
}

mediaApi.tabs.onUpdated.addListener((tabId, change) => {
  // A new page in the tab: what the last one played no longer applies.
  if (change.status === "loading" && change.url) {
    mediaReady.then(() => {
      tabMedia.delete(tabId);
      saveMedia();
      updateBadge(tabId);
    });
  }
});
mediaApi.tabs.onRemoved.addListener((tabId) => mediaReady.then(() => { tabMedia.delete(tabId); saveMedia(); }));

mediaApi.runtime.onMessage.addListener((message, sender, sendResponse) => {
  if (message && message.type === "page-media") {
    mediaReady.then(() => sendResponse(tabMedia.get(message.tabId) || []));
    return true;
  }
  return false;
});
