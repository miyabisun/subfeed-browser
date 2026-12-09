// Runs in pages that are not YouTube or Google: the list of videos and its sign-in.
// Tells the page it is inside this app, and passes on its requests to open a video or check for updates.
document.documentElement.dataset.videoHost = "1";
document.documentElement.dataset.videoHostUpdate = "1";

function tellApp(message) {
  return browser.runtime.sendNativeMessage("browser", message).catch(() => {});
}

tellApp({ type: "host-info" }).then((version) => {
  if (typeof version === "string" && version) {
    document.documentElement.dataset.videoHostVersion = version;
  }
});

window.addEventListener("message", (event) => {
  if (event.source !== window || event.origin !== location.origin) return;
  const message = event.data;
  if (!message || message.source !== "youtube-sub-feed") return;
  if (message.type === "open-video") {
    if (typeof message.url !== "string") return;
    // The app checks the address again before it opens anything.
    tellApp({ type: message.type, url: message.url });
    return;
  }
  if (message.type === "check-update") {
    tellApp({ type: message.type });
  }
});

// What the page marks with data-video-host-keep stays in view above an open video. The app
// needs to know where on the screen it ends, and where what it has opened out of itself ends:
// a menu under a header shows over the video while it is open.
const KEEP = "[data-video-host-keep]";
let told;
let measuring = false;
const sizes = new ResizeObserver(measureSoon);
const watched = new Set();

function measure() {
  measuring = false;
  const kept = document.querySelectorAll(KEEP);
  let bottom = 0;
  let over = 0;
  for (const part of kept) {
    const place = part.getBoundingClientRect();
    bottom = Math.max(bottom, place.bottom);
    // What hangs out of the part counts into how far its content reaches.
    over = Math.max(over, place.top + part.clientTop + part.scrollHeight);
  }
  // In pixels of the screen, also while the page is zoomed by a pinch.
  const view = window.visualViewport;
  const onScreen = (y) =>
    Math.max(
      0,
      Math.round(
        (y - (view?.offsetTop ?? 0)) * (view?.scale ?? 1) * devicePixelRatio
      )
    );
  const edges = { bottom: onScreen(bottom), over: onScreen(over) };
  // Watching a part reports its size once more: only start with the parts that are new.
  for (const part of watched) {
    if (part.isConnected && part.matches(KEEP)) continue;
    sizes.unobserve(part);
    watched.delete(part);
  }
  for (const part of kept) {
    if (watched.has(part)) continue;
    sizes.observe(part);
    watched.add(part);
  }
  const report = `${edges.bottom} ${edges.over}`;
  if (report === told) return;
  told = report;
  tellApp({ type: "keep", ...edges });
}

// A timer, not the next frame: behind a video that covers it, the page draws no frames.
function measureSoon() {
  if (measuring) return;
  measuring = true;
  setTimeout(measure, 50);
}

function touchesWatched(node) {
  if (!(node instanceof Node)) return false;
  for (const part of watched) {
    if (part === node || part.contains(node) || node.contains(part)) {
      return true;
    }
  }
  return false;
}

function listTouchesKeep(nodes) {
  for (const node of nodes) {
    if (node.nodeType !== Node.ELEMENT_NODE) continue;
    if (node.matches(KEEP) || node.querySelector(KEEP)) return true;
  }
  return false;
}

function listHasElement(nodes) {
  for (const node of nodes) {
    if (node.nodeType === Node.ELEMENT_NODE) return true;
  }
  return false;
}

new MutationObserver((changes) => {
  for (const change of changes) {
    const addsOrRemovesElement =
      change.type === "childList" &&
      (listHasElement(change.addedNodes) ||
        listHasElement(change.removedNodes));
    const addsOrRemovesKeep =
      addsOrRemovesElement &&
      (listTouchesKeep(change.addedNodes) ||
        listTouchesKeep(change.removedNodes));
    if (
      isKeepMutationRelevant({
        type: change.type,
        attributeName: change.attributeName,
        touchesWatched:
          touchesWatched(change.target) ||
          (watched.size > 0 && change.target === document.body),
        addsOrRemovesKeep,
        addsOrRemovesElement,
      })
    ) {
      measureSoon();
      return;
    }
  }
}).observe(document, {
  subtree: true,
  childList: true,
  attributes: true,
  attributeFilter: ["data-video-host-keep", "class", "style", "hidden"],
});
function measureOnScroll() {
  if (watched.size === 0) return;
  measureSoon();
}
window.addEventListener("resize", measureSoon);
window.addEventListener("scroll", measureOnScroll, {
  capture: true,
  passive: true,
});
window.visualViewport?.addEventListener("resize", measureSoon);
window.visualViewport?.addEventListener("scroll", measureOnScroll);
measureSoon();
