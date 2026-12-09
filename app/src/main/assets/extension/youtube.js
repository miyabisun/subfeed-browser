function tellApp(message) {
  browser.runtime.sendNativeMessage("browser", message);
}

// YouTube leaves a video that was opened by its address waiting on its poster.
// The tap that opened it already asked for it to play, so press play for the user.
if (/^\/(watch|shorts\/)/.test(location.pathname)) {
  const giveUp = Date.now() + 15000;
  const timer = setInterval(() => {
    const video = document.querySelector("video");
    if ((video && !video.paused) || Date.now() > giveUp)
      return clearInterval(timer);
    const play = document.querySelector(
      ".ytp-cued-thumbnail-overlay .ytp-large-play-button"
    );
    if (play?.offsetParent) play.click();
  }, 300);
}

// The entry in YouTube's menus that opens the YouTube app has no link to tell it by, only its
// label. Mark it, so youtube.css removes it with the other invitations to the app.
const OPEN_APP = /^\s*(アプリを開く|アプリで開く|Open app|Open in app)\s*$/i;
const CONTROLS = "a, button, input, select, [role=menuitem]";
const PLAYER_NOISE = "#movie_player, .html5-video-player";
const PLAYER_CHROME_NOISE =
  ".ytp-time-display, .ytp-progress-bar-container, .caption-window, .ytp-caption-segment";
const SKIP_SCAN_TAGS = new Set([
  "script",
  "style",
  "svg",
  "path",
  "video",
  "canvas",
]);
const marked = new Set();
function controls(element) {
  return (
    element.querySelectorAll(CONTROLS).length +
    (element.matches(CONTROLS) ? 1 : 0)
  );
}
function markOpenAppText(text) {
  if (!OPEN_APP.test(text.data)) return;
  // The whole entry: the largest element that says nothing else and holds nothing else to
  // press. A bar of buttons that are only icons says nothing else either.
  let entry = text.parentElement;
  if (!entry) return;
  const own = controls(entry);
  for (
    let around = entry.parentElement;
    around &&
    OPEN_APP.test(around.textContent) &&
    controls(around) <= Math.max(own, 1);
    around = around.parentElement
  )
    entry = around;
  if (!entry.hasAttribute("data-open-app")) {
    entry.setAttribute("data-open-app", "");
  }
  marked.add(entry);
}

// YouTube shows a channel's handle as it stands in the channel's address, escapes and all.
// handle.js reads it; what the user is writing stays as written.
const ESCAPE = /%[0-9a-f]{2}/i;
// A handle is short. A script of the page is text too, and long: it is not read for one.
const HANDLE_AT_MOST = 300;
function saidBefore(text) {
  // The "@" may stand in an element of its own, beside the one that holds the name.
  let node = text;
  for (let up = 0; node && !node.previousSibling && up < 3; up++)
    node = node.parentNode;
  return node?.previousSibling?.textContent ?? "";
}
function readHandleText(text) {
  if (text.data.length > HANDLE_AT_MOST || !ESCAPE.test(text.data)) return;
  if (text.parentElement?.isContentEditable) return;
  const readable = readableHandle(text.data, saidBefore(text));
  if (readable !== null) text.data = readable;
}
function scanSubtree(root) {
  if (root.nodeType === Node.TEXT_NODE) {
    markOpenAppText(root);
    readHandleText(root);
    return;
  }
  if (root.nodeType !== Node.ELEMENT_NODE) return;
  if (SKIP_SCAN_TAGS.has(root.localName)) return;
  const texts = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  for (let text = texts.nextNode(); text; text = texts.nextNode()) {
    const parentTag = text.parentElement?.localName;
    if (parentTag && SKIP_SCAN_TAGS.has(parentTag)) continue;
    markOpenAppText(text);
    readHandleText(text);
  }
}

new MutationObserver((changes) => {
  const dirtyMarked = new Set();
  for (const entry of marked) {
    if (!entry.isConnected) marked.delete(entry);
  }
  let structural = location.href !== lastVideoPath;
  for (const change of changes) {
    const targetEl =
      change.target.nodeType === Node.ELEMENT_NODE
        ? change.target
        : change.target.parentElement;
    if (
      isPlaybackNoiseTarget({
        inPlayer: Boolean(targetEl?.closest(PLAYER_NOISE)),
        inPlayerChrome: Boolean(targetEl?.closest(PLAYER_CHROME_NOISE)),
        isCharacterData: change.type === "characterData",
      })
    ) {
      continue;
    }
    for (const entry of marked) {
      if (entry.contains(change.target)) dirtyMarked.add(entry);
    }
    if (change.type === "characterData") {
      markOpenAppText(change.target);
      readHandleText(change.target);
      continue;
    }
    for (const node of change.addedNodes) {
      if (node.nodeType === Node.ELEMENT_NODE) {
        structural = true;
        scanSubtree(node);
      } else if (node.nodeType === Node.TEXT_NODE) {
        markOpenAppText(node);
        readHandleText(node);
      }
    }
    if (!structural) {
      for (const node of change.removedNodes) {
        if (node.nodeType === Node.ELEMENT_NODE) {
          structural = true;
          break;
        }
      }
    }
  }
  // Re-validate only marked elements whose own subtree mutated, without unmarking stable ones.
  for (const entry of dirtyMarked) {
    if (!entry.isConnected) {
      marked.delete(entry);
      continue;
    }
    if (OPEN_APP.test(entry.textContent) && controls(entry) <= 1) continue;
    entry.removeAttribute("data-open-app");
    marked.delete(entry);
    scanSubtree(entry);
  }
  if (structural) {
    lookAtCommentsSoon();
    lookAtPageSoon();
  }
}).observe(document, { subtree: true, childList: true, characterData: true });

// What else follows the page as YouTube builds and changes it, a moment after it changed.
let pageLook = 0;
function lookAtPageSoon() {
  pageLook ||= setTimeout(() => {
    pageLook = 0;
    lookAtLogo();
    lookAtStage();
    lookAtInvitation();
    if (location.href !== lastVideoPath) {
      lastVideoPath = location.href;
      closeVideoContextMenu();
      cancelActivePress();
    }
  }, 250);
}

// YouTube greets a visitor who is not signed in with a dialog that invites to its app, over the
// video the user just opened. youtube.css removes the invitation; invitation.js decides whether
// what is left is closed for the user.
const DIALOGS =
  "#dialog-container, tp-yt-paper-dialog, yt-dialog-view-model, ytm-dialog";
function lookAtInvitation() {
  for (const dialog of document.querySelectorAll(DIALOGS)) {
    const controls = [...dialog.querySelectorAll("a, button")];
    if (controls.length === 0) continue;
    // The veil behind a dialog is a way to close it too, but not one that shows.
    const shown = controls.filter(
      (control) =>
        control.getClientRects().length > 0 && !control.closest("ytw-scrim")
    );
    const closes = shown.filter(
      (control) =>
        isCloseLabel(control.getAttribute("aria-label")) ||
        isCloseLabel(control.textContent)
    );
    const close = closesInvitation({
      invites: controls.some((control) =>
        isAppInviteControl({
          href: control.getAttribute("href"),
          openApp:
            control.hasAttribute("data-open-app") ||
            control.closest("[data-open-app]") !== null,
        })
      ),
      closes: closes.length,
      others: shown.length - closes.length,
    });
    if (close) {
      closes[0].click();
      return;
    }
  }
}

// On a wide screen YouTube keeps a column free beside a video, for the recommendations this app
// removes. Open the comments there: press the way into them, as the user would. comments.js
// decides when; what is noted here is about one video and starts over with the next.
const COMMENTS_BOX = "yt-video-metadata-carousel-view-model";
const comments = { video: null, seen: false, presses: 0, pressedAt: 0 };
let commentsLook = 0;
function showing(element) {
  return (
    element.getClientRects().length > 0 &&
    getComputedStyle(element).visibility !== "hidden"
  );
}
function watchPage() {
  return location.pathname === "/watch"
    ? document.querySelector("ytm-watch")
    : null;
}
// How wide a column YouTube keeps free beside the video, 0 in one column. A video that has the
// whole screen has no such column: the page under it is out of sight.
function columnBeside() {
  const watch = watchPage();
  if (!watch || document.documentElement.hasAttribute("data-stage")) return 0;
  return parseFloat(getComputedStyle(watch).marginRight);
}
function panelsShowing() {
  return [...document.querySelectorAll("ytm-engagement-panel")].filter(showing);
}
function commentsPanel() {
  return panelsShowing().find((panel) =>
    panel.querySelector(".engagement-panel-comments-section")
  );
}
// The way into the comments under the video, if this video has one. It need not be in sight:
// under a video that has the whole screen, the page is there but hidden.
function commentsEntry() {
  return [...document.querySelectorAll(COMMENTS_BOX)].find(
    (box) =>
      box.getClientRects().length > 0 &&
      leadsToComments([...box.querySelectorAll("*")].map((e) => e.localName))
  );
}
function lookAtComments() {
  commentsLook = 0;
  const video = new URLSearchParams(location.search).get("v");
  const beside = columnBeside();
  // youtube.css keeps a pull inside the panel in that column from reading the page again.
  document.documentElement.toggleAttribute("data-comments-beside", beside > 0);
  lookAtHold();
  if (video !== comments.video) {
    // YouTube changes videos without loading a page. What shows now may still be the last
    // one's: look again in a moment.
    Object.assign(comments, { video, seen: false, presses: 0, pressedAt: 0 });
    return lookAtCommentsSoon();
  }
  if (!watchPage()) return;
  const panels = panelsShowing();
  if (commentsPanel()) comments.seen = true;
  const entry = commentsEntry();
  const open = opensComments({
    path: location.pathname,
    beside,
    fullScreen: document.fullscreenElement !== null,
    entry: entry !== undefined,
    panel: panels.length > 0,
    seen: comments.seen,
    presses: comments.presses,
    sincePress: Date.now() - comments.pressedAt,
  });
  if (!open) return;
  comments.presses++;
  comments.pressedAt = Date.now();
  entry.click();
  // If nothing shows, comments.js may want another press.
  setTimeout(lookAtCommentsSoon, PRESS_AGAIN_AFTER);
}
function lookAtCommentsSoon() {
  commentsLook ||= setTimeout(lookAtComments, 250);
}
// Turning the device changes the columns without changing the page.
window.addEventListener("resize", lookAtCommentsSoon);
document.addEventListener("fullscreenchange", lookAtCommentsSoon);

// While a panel is open, YouTube holds the page under it: `inert` on this element, the video's
// title, buttons and description. Nothing in it takes a press then, though beside the video the
// panel covers none of it. comments.js decides when the hold comes off and when it goes back.
// The player and the top bar are outside this element; a dialog holds the whole app instead.
const HELD_PAGE = ".page-container";
let liftedHold = false;
function lookAtHold() {
  const page = document.querySelector(HELD_PAGE);
  if (!page) return;
  const panel = panelsShowing().length > 0;
  const act = holdOnPage({
    beside: columnBeside(),
    panel,
    held: page.hasAttribute("inert"),
    lifted: liftedHold,
  });
  if (act === "lift") page.removeAttribute("inert");
  if (act === "restore") page.setAttribute("inert", "");
  liftedHold = panel && (liftedHold || act === "lift");
}
// YouTube holds the page again whenever a panel opens or closes over another. Its own mark of
// an open panel changes just before it lets go. A like shows in the same way, as an attribute.
// Coalesce bursts into one frame so repeated attribute changes do not cause repeated reflows.
let attrRaf = 0;
let pendingHold = false;
let pendingStage = false;
new MutationObserver((changes) => {
  const attrs = [];
  for (const change of changes) {
    if (change.attributeName) attrs.push(change.attributeName);
  }
  if (needsHoldCheck(attrs)) pendingHold = true;
  if (needsStageCheck({ attrs, stageActive: staged.told })) pendingStage = true;
  if (!pendingHold && !pendingStage) return;
  if (attrRaf) return;
  attrRaf = requestAnimationFrame(() => {
    attrRaf = 0;
    const runHold = pendingHold;
    const runStage = pendingStage;
    pendingHold = false;
    pendingStage = false;
    if (runHold) lookAtHold();
    if (runStage) lookAtStage();
  });
}).observe(document, {
  subtree: true,
  attributes: true,
  attributeFilter: ["inert", "engagement-panel-open", "aria-pressed"],
});

// In one column YouTube takes a touch on the player for its own. Beside a free column it leaves
// the touch to the page, and the app took a move down from the player for a pull on the page
// and read it again. pull.js decides which touches this script takes in YouTube's place, at
// their first move: the engine tells the app then whose the touch is.
const PLAYER = "#player-container-id, #player, .html5-video-player";
let touchBegan = null;
function onPlayer(target, touch) {
  if (target instanceof Element && target.closest(PLAYER)) return true;
  // Told by its place as well: YouTube builds its pages differently signed in and signed out.
  const place = document.querySelector("video")?.getBoundingClientRect();
  return (
    place !== undefined &&
    touch.clientX >= place.left &&
    touch.clientX <= place.right &&
    touch.clientY >= place.top &&
    touch.clientY <= place.bottom
  );
}
window.addEventListener(
  "touchstart",
  (event) => {
    const touch = event.touches[0];
    touchBegan = {
      x: touch.clientX,
      y: touch.clientY,
      onPlayer: onPlayer(event.target, touch),
    };
  },
  { capture: true, passive: true }
);
window.addEventListener(
  "touchmove",
  (event) => {
    const began = touchBegan;
    touchBegan = null;
    if (!began || !event.cancelable) return;
    const touch = event.touches[0];
    const take = takesTouch({
      beside: columnBeside(),
      fullScreen: document.fullscreenElement !== null,
      onPlayer: began.onPlayer,
      fingers: event.touches.length,
      scrolled: window.scrollY,
      across: touch.clientX - began.x,
      down: touch.clientY - began.y,
    });
    // The move still reaches the player: its own gestures stay as they are.
    if (take) event.preventDefault();
  },
  { capture: true, passive: false }
);

// A phone on its side is too low for YouTube's page, so the video gets the whole screen there.
// stage.js decides when, and where the video goes; youtube.css lays the page out from what is
// noted on <html> here. The icons in the bands stand in for the page that is out of sight: the
// way back, YouTube's own like button and YouTube's own comments.
const VIDEO_ACTION_BAR =
  "ytm-slim-video-action-bar-renderer, yt-compactify-video-action-bar-view-model";
const VIDEO_LIKE_PRIMARY = `:is(${VIDEO_ACTION_BAR}) like-button-view-model button`;
const VIDEO_DISLIKE_PRIMARY = `:is(${VIDEO_ACTION_BAR}) dislike-button-view-model button`;
const VIDEO_OVERFLOW = `:is(${VIDEO_ACTION_BAR}) :is(.slim-action-more-button button, ytm-menu button, yt-overflow-menu-button-view-model button)`;
function findVideoLikeButton() {
  const direct = document.querySelector(VIDEO_LIKE_PRIMARY);
  if (direct) return direct;
  for (const button of document.querySelectorAll(
    `:is(${VIDEO_ACTION_BAR}) button[aria-pressed]`
  )) {
    if (button.closest("dislike-button-view-model")) continue;
    if (button.closest(VIDEO_OVERFLOW)) continue;
    if (!isLikeLabel(button.getAttribute("aria-label") || button.textContent))
      continue;
    return button;
  }
  return null;
}
function findVideoDislikeButton() {
  const direct = document.querySelector(VIDEO_DISLIKE_PRIMARY);
  if (direct) return direct;
  for (const button of document.querySelectorAll(
    `:is(${VIDEO_ACTION_BAR}) button`
  )) {
    if (isDislikeLabel(button.getAttribute("aria-label") || button.textContent))
      return button;
  }
  return null;
}
const PANEL_CLOSE = ".engagement-panel-section-list-header button";
const staged = { told: false, icons: null, bands: null, places: null };
function stageIcons() {
  if (staged.icons?.isConnected) return staged.icons;
  const icons = document.createElement("div");
  icons.id = "subfeed-stage";
  const button = (name, label) => {
    const made = document.createElement("button");
    made.type = "button";
    made.dataset.stage = name;
    made.setAttribute("aria-label", label);
    return made;
  };
  const pair = document.createElement("div");
  pair.append(button("like", "高く評価"), button("comments", "コメント"));
  icons.append(button("back", "戻る"), pair);
  icons.addEventListener("click", (event) => {
    const pressed = event.target.closest?.("[data-stage]")?.dataset.stage;
    if (pressed === "back") tellApp({ type: "back" });
    if (pressed === "like") allowAndClick(findVideoLikeButton());
    // The same icon closes the comments it opened.
    if (pressed === "comments")
      (commentsPanel()?.querySelector(PANEL_CLOSE) ?? commentsEntry())?.click();
  });
  // Beside <body>, not in it: YouTube holds everything in the body under its dialogs.
  document.documentElement.append(icons);
  return (staged.icons = icons);
}
function lookAtStage() {
  const root = document.documentElement;
  if (!root) return lookAtPageSoon();
  const on = stages({
    path: location.pathname,
    screenWidth: screen.width,
    screenHeight: screen.height,
    fullScreen: document.fullscreenElement !== null,
  });
  // The app hides the list's header and the system's bars around the video.
  if (on !== staged.told) {
    staged.told = on;
    tellApp({ type: "stage", on });
  }
  if (!on) {
    if (root.hasAttribute("data-stage")) root.removeAttribute("data-stage");
    staged.icons?.remove();
    staged.bands = null;
    staged.places = null;
    return;
  }
  // The icons' own box carries the strips the device keeps clear for its camera, as padding.
  const icons = stageIcons();
  const strips = getComputedStyle(icons);
  const layout = stageLayout({
    width: innerWidth,
    height: innerHeight,
    panel: panelsShowing().length > 0,
    safe: {
      top: parseFloat(strips.paddingTop) || 0,
      right: parseFloat(strips.paddingRight) || 0,
      bottom: parseFloat(strips.paddingBottom) || 0,
      left: parseFloat(strips.paddingLeft) || 0,
    },
  });
  if (staged.bands !== layout.bands) {
    staged.bands = layout.bands;
    root.setAttribute("data-stage", layout.bands);
  }
  const places = {
    left: layout.left,
    top: layout.top,
    width: layout.width,
    height: layout.height,
    panel: layout.panel,
    "back-left": layout.back.left,
    "back-top": layout.back.top,
    "pair-right": layout.pair.right,
    "pair-bottom": layout.pair.bottom,
  };
  for (const [prop, value] of diffStageProps(staged.places, places)) {
    root.style.setProperty(prop, value);
  }
  staged.places = places;
  // An icon shows only for what this video has: a live stream has no comments to open.
  const like = findVideoLikeButton();
  const open = commentsPanel() !== undefined;
  showIcon(icons, "like", like, like?.getAttribute("aria-pressed") === "true");
  showIcon(icons, "comments", open || commentsEntry(), open);
}
// Writes only what changed: this script watches the page for the same attribute.
function showIcon(icons, name, there, pressed) {
  const icon = icons.querySelector(`[data-stage=${name}]`);
  if (icon.hidden === Boolean(there)) icon.hidden = !there;
  if (icon.getAttribute("aria-pressed") !== String(pressed))
    icon.setAttribute("aria-pressed", String(pressed));
}
// Turning the device is the moment the layout changes: no waiting then.
window.addEventListener("resize", lookAtStage);
screen.orientation?.addEventListener("change", lookAtStage);
document.addEventListener("fullscreenchange", lookAtStage);
lookAtStage();

// YouTube's logo leads to its home, away from the video the list opened. In its place goes the
// way back: a press on it goes where the back gesture goes, and ends at the list. YouTube
// builds its top bar differently signed in and signed out, so the logo is told by more than one
// sign: its element, a name that says logo, a link to the home page, or a label that starts
// with YouTube. youtube.css draws the arrow over what is marked here.
const HOME_LOGO =
  "ytm-home-logo, #home-icon, .mobile-topbar-logo, .mobile-topbar-header-endpoint";
const TOP_BAR =
  "header, [role=banner], ytm-mobile-topbar-renderer, .shorts-header";
const HOME_LABEL = /^\s*YouTube(?!.*(検索|search))/i;
const BACK = "data-subfeed-back";
// Only the bar along the top of the screen: other headers further down keep their links.
function alongTheTop(bar) {
  const place = bar?.getBoundingClientRect();
  return place !== undefined && place.top <= 8 && place.height <= 160;
}
function saysHome(part) {
  if (part.matches(HOME_LOGO)) return true;
  const names = `${part.localName} ${part.id} ${
    part.getAttribute("class") ?? ""
  }`;
  if (/logo/i.test(names)) return true;
  if (HOME_LABEL.test(part.getAttribute("aria-label") ?? "")) return true;
  return (
    part.localName === "a" &&
    part.pathname === "/" &&
    /youtube\.com$/.test(part.hostname)
  );
}
function leadsHome(target) {
  if (!(target instanceof Element)) return false;
  if (target.closest(`[${BACK}], ${HOME_LOGO}`)) return true;
  const bar = target.closest(TOP_BAR);
  if (!alongTheTop(bar)) return false;
  for (let part = target; part && part !== bar; part = part.parentElement)
    if (saysHome(part)) return true;
  return false;
}
// The whole logo is the outermost part of the bar that says so.
const barColorCache = new WeakMap();
function lookAtLogo() {
  const dark = document.documentElement?.hasAttribute("dark") ? "1" : "0";
  const scheme = window.matchMedia?.("(prefers-color-scheme: dark)").matches
    ? "1"
    : "0";
  for (const bar of document.querySelectorAll(TOP_BAR)) {
    let backs = bar.querySelectorAll(`[${BACK}]`);
    let newlyMarked = false;
    if (backs.length === 0) {
      if (!alongTheTop(bar)) continue;
      for (const part of bar.querySelectorAll("*")) {
        if (part.closest(`[${BACK}]`) || !saysHome(part)) continue;
        part.setAttribute(BACK, "");
        part.setAttribute("role", "button");
        part.setAttribute("aria-label", "戻る");
        newlyMarked = true;
      }
      backs = bar.querySelectorAll(`[${BACK}]`);
      if (backs.length === 0) continue;
    }
    const mode = bar.getAttribute("data-mode") ?? "";
    const key = `${bar.className}|${mode}|${dark}|${scheme}|${location.pathname}`;
    if (!newlyMarked && barColorCache.get(bar) === key) continue;
    // The arrow takes the colour of the bar's own icons: over a video YouTube darkens the bar,
    // whatever the colours of the page.
    const peer = [...bar.querySelectorAll("button, a")].find(
      (control) =>
        !control.closest(`[${BACK}]`) && control.getClientRects().length > 0
    );
    const colour = peer ? getComputedStyle(peer).color : "";
    for (const back of backs) {
      if (back.style.color !== colour) back.style.color = colour;
    }
    if (colour) barColorCache.set(bar, key);
  }
}
// This script starts before the page's own, so these listeners hear a press first and keep
// every part of it from YouTube. The touch itself goes on: the click that ends a tap is the
// press that goes back.
for (const type of [
  "click",
  "pointerdown",
  "pointerup",
  "mousedown",
  "mouseup",
  "touchstart",
  "touchend",
])
  window.addEventListener(
    type,
    (event) => {
      if (!leadsHome(event.target)) return;
      event.stopImmediatePropagation();
      if (type !== "click") return;
      event.preventDefault();
      if (event.isTrusted) tellApp({ type: "back" });
    },
    { capture: true }
  );

// Video and comment like/dislike and context menu controls.
// actions.js holds the pure classification and gesture rules; this section wires them to
// m.youtube.com's video action bar, stage like icon, and comment renderers.
const COMMENT_LIKE_ICON =
  ".YtmCommentRendererDetails > .YtmCommentRendererIcons:first-of-type";
const COMMENT_REPLY_ICON =
  ".YtmCommentRendererDetails > .YtmCommentRendererIcons:nth-of-type(3)";
const COMMENT_MENU_BUTTON =
  ".YtmCommentRendererMenu, .YtmCommentRendererMoreOption";
const COMMENT_MENU_BUTTON_QUERY =
  "button.YtmCommentRendererMenu, button.YtmCommentRendererMoreOption, .YtmCommentRendererMenu button, .YtmCommentRendererMoreOption button";
const COMMENT_MENU_TRIGGER = "button.YtmCommentRendererContent";
const MENU_ITEM_SELECTOR =
  "ytm-toggle-menu-service-item-renderer, ytm-menu-service-item-renderer, ytm-menu-navigation-item-renderer, yt-list-item-view-model, [role=menuitem]";

let bypassClickTarget = null;
let suppressClick = null;
let activePress = null;
let silentMenuCleanup = null;
let overflowInjectCleanup = null;
let videoSheet = null;
let lastVideoPath = location.href;

function armSuppressClick(target) {
  suppressClick = { target: asElement(target), until: Date.now() + 800 };
}

function isSuppressedClick(rawTarget) {
  if (!suppressClick) return false;
  if (Date.now() >= suppressClick.until) {
    suppressClick = null;
    return false;
  }
  const el = asElement(rawTarget);
  if (!el) return false;
  if (
    el.closest(
      "#subfeed-action-sheet, bottom-sheet-container, #menu, ytm-dialog, yt-dialog-view-model, tp-yt-paper-dialog, #dialog-container"
    )
  ) {
    suppressClick = null;
    return false;
  }
  const origin = suppressClick.target;
  if (
    origin &&
    (el === origin ||
      origin.contains(el) ||
      el.contains(origin) ||
      (origin.closest("ytm-comment-renderer") &&
        origin.closest("ytm-comment-renderer") ===
          el.closest("ytm-comment-renderer")))
  ) {
    suppressClick = null;
    return true;
  }
  return false;
}

function allowAndClick(element) {
  if (!element) return;
  bypassClickTarget = element;
  try {
    element.click();
  } finally {
    if (bypassClickTarget === element) bypassClickTarget = null;
  }
}

function asElement(node) {
  if (node instanceof Element) return node;
  return node?.parentElement ?? null;
}

function isVideoLikeElement(el) {
  if (el.closest(`${VIDEO_LIKE_PRIMARY}, #subfeed-stage [data-stage=like]`))
    return true;
  if (document.querySelector(VIDEO_LIKE_PRIMARY)) return false;
  const btn = el.closest(`:is(${VIDEO_ACTION_BAR}) button[aria-pressed]`);
  if (!btn || btn.closest("dislike-button-view-model")) return false;
  if (btn.closest(VIDEO_OVERFLOW)) return false;
  return isLikeLabel(btn.getAttribute("aria-label") || btn.textContent);
}

function describePressTarget(rawTarget) {
  const el = asElement(rawTarget);
  if (!el || el.closest("#subfeed-action-sheet")) {
    return { kind: "none", comment: null, trigger: null };
  }
  const comment = el.closest("ytm-comment-renderer");
  const inComment = Boolean(comment);
  const isCommentLink = inComment && Boolean(el.closest("a"));
  const isCommentExpand =
    inComment && Boolean(el.closest(".YtmCommentRendererExpand"));
  const isCommentLike = inComment && Boolean(el.closest(COMMENT_LIKE_ICON));
  const isCommentReply = inComment && Boolean(el.closest(COMMENT_REPLY_ICON));
  const isCommentMenuButton =
    inComment && Boolean(el.closest(COMMENT_MENU_BUTTON));
  const isCommentMenu = inComment && Boolean(el.closest(COMMENT_MENU_TRIGGER));
  const videoLike = !inComment && isVideoLikeElement(el);
  const videoOverflowBtn = !inComment ? el.closest(VIDEO_OVERFLOW) : null;
  const kind = classifyPressTarget({
    inComment,
    isCommentLink,
    isCommentExpand,
    isCommentLike,
    isCommentReply,
    isCommentMenuButton,
    isCommentMenu,
    isVideoLike: videoLike,
    isVideoOverflow: Boolean(videoOverflowBtn),
  });
  const commentTrigger =
    comment?.querySelector("button.YtmCommentRendererContent") ??
    comment?.querySelector("button.YtmCommentRendererMenu") ??
    null;
  return {
    kind,
    comment,
    trigger: commentTrigger ?? videoOverflowBtn ?? null,
  };
}

function openYouTubeMenuContainer() {
  const sheet = document.querySelector("bottom-sheet-container:not([hidden])");
  if (sheet && sheet.childElementCount > 0) return sheet;
  const menu = document.getElementById("menu");
  if (menu && menu.childElementCount > 0) return menu;
  return null;
}

function closeYouTubeMenu(container) {
  const active =
    container && container.isConnected && !container.hidden
      ? container
      : openYouTubeMenuContainer();
  if (!active) return;
  active.removeAttribute("data-subfeed-has-dislike");
  const scrim = active.querySelector("ytw-scrim");
  if (scrim) {
    scrim.click();
    return;
  }
  const closeBtn = active.querySelector(
    "button.ytWebScrimHiddenButton, button[aria-label='閉じる'], button[aria-label='Close']"
  );
  if (closeBtn) {
    closeBtn.click();
    return;
  }
  if (location.hash === "#menu") history.back();
}

function collectMenuItems(container) {
  const seen = new Set();
  const entries = [];
  for (const el of container.querySelectorAll(MENU_ITEM_SELECTOR)) {
    const clickTarget = el.querySelector("button, a") ?? el;
    if (seen.has(clickTarget)) continue;
    seen.add(clickTarget);
    entries.push({
      clickTarget,
      text: (el.textContent ?? "").trim(),
      ariaLabel:
        clickTarget.getAttribute("aria-label") ??
        el.getAttribute("aria-label") ??
        "",
      isToggle: el.localName === "ytm-toggle-menu-service-item-renderer",
      disabled:
        clickTarget.hasAttribute("disabled") ||
        clickTarget.getAttribute("aria-disabled") === "true",
    });
  }
  return entries;
}

function hasVisibleDialog() {
  for (const dialog of document.querySelectorAll(DIALOGS)) {
    if (dialog.getClientRects().length > 0) return true;
  }
  return false;
}

function clearSilentMenu() {
  if (silentMenuCleanup) {
    silentMenuCleanup();
    silentMenuCleanup = null;
  }
  document.documentElement?.removeAttribute("data-subfeed-silent-menu");
}

function triggerCommentMenuAction(comment, findIndex, { closeAfter }) {
  const trigger =
    comment?.querySelector("button.YtmCommentRendererContent") ??
    comment?.querySelector(COMMENT_MENU_BUTTON_QUERY);
  if (!trigger) return;
  clearSilentMenu();
  document.documentElement?.setAttribute("data-subfeed-silent-menu", "");

  let finished = false;
  let observer = null;
  let timeout = 0;
  let closeRaf = 0;
  let closeTimer = 0;

  const stop = () => {
    if (finished) return;
    finished = true;
    observer?.disconnect();
    clearTimeout(timeout);
    cancelAnimationFrame(closeRaf);
    clearTimeout(closeTimer);
    silentMenuCleanup = null;
  };
  silentMenuCleanup = stop;

  const tryPickItem = () => {
    if (finished) return;
    if (hasVisibleDialog()) {
      stop();
      document.documentElement?.removeAttribute("data-subfeed-silent-menu");
      return;
    }
    const container = openYouTubeMenuContainer();
    if (!container) return;
    const items = collectMenuItems(container);
    if (!items.some((i) => i.text || i.ariaLabel)) return;
    const index = findIndex(items);
    observer?.disconnect();
    clearTimeout(timeout);
    if (index >= 0) {
      items[index].clickTarget.click();
      if (closeAfter) {
        closeRaf = requestAnimationFrame(() => {
          closeTimer = setTimeout(() => {
            if (finished) return;
            stop();
            closeYouTubeMenu(container);
            document.documentElement?.removeAttribute(
              "data-subfeed-silent-menu"
            );
          }, 50);
        });
      } else {
        stop();
        document.documentElement?.removeAttribute("data-subfeed-silent-menu");
      }
    } else {
      stop();
      document.documentElement?.removeAttribute("data-subfeed-silent-menu");
    }
  };

  observer = new MutationObserver(tryPickItem);
  if (document.body) {
    observer.observe(document.body, {
      subtree: true,
      childList: true,
      attributes: true,
      attributeFilter: ["hidden"],
    });
  }
  timeout = setTimeout(() => {
    stop();
    document.documentElement?.removeAttribute("data-subfeed-silent-menu");
  }, 800);

  allowAndClick(trigger);
  tryPickItem();
}

function triggerCommentLike(comment) {
  triggerCommentMenuAction(comment, findCommentLikeMenuIndex, {
    closeAfter: true,
  });
}

function triggerCommentReply(comment) {
  triggerCommentMenuAction(comment, findCommentReplyMenuIndex, {
    closeAfter: false,
  });
}

function openCommentContextMenu(comment) {
  clearSilentMenu();
  const trigger =
    comment?.querySelector(COMMENT_MENU_BUTTON_QUERY) ??
    comment?.querySelector("button.YtmCommentRendererContent");
  allowAndClick(trigger);
}

function isDarkPage() {
  if (document.documentElement?.hasAttribute("dark")) return true;
  if (window.matchMedia?.("(prefers-color-scheme: dark)").matches) return true;
  const bg = document.body && getComputedStyle(document.body).backgroundColor;
  const rgb = bg?.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/);
  if (!rgb || (rgb[4] !== undefined && Number(rgb[4]) === 0)) return false;
  return (Number(rgb[1]) + Number(rgb[2]) + Number(rgb[3])) / 3 < 128;
}

function closeVideoContextMenu() {
  if (!videoSheet) return;
  videoSheet.remove();
  videoSheet = null;
}

function openVideoContextMenu() {
  const likeBtn = findVideoLikeButton();
  const dislikeBtn = findVideoDislikeButton();
  const overflowBtn = document.querySelector(VIDEO_OVERFLOW);
  const items = videoMenuItems({
    hasLike: Boolean(likeBtn),
    liked: likeBtn?.getAttribute("aria-pressed") === "true",
    hasDislike: Boolean(dislikeBtn),
    disliked: dislikeBtn?.getAttribute("aria-pressed") === "true",
    hasMore: Boolean(overflowBtn),
  });
  if (items.length === 0) return;

  closeVideoContextMenu();
  const sheet = document.createElement("div");
  sheet.id = "subfeed-action-sheet";
  sheet.setAttribute("role", "dialog");
  sheet.setAttribute("aria-modal", "true");
  sheet.setAttribute("aria-label", "動画の操作");
  sheet.dataset.theme = isDarkPage() ? "dark" : "light";

  const scrim = document.createElement("button");
  scrim.type = "button";
  scrim.className = "subfeed-sheet-scrim";
  scrim.setAttribute("aria-label", "閉じる");
  scrim.addEventListener("click", closeVideoContextMenu);

  const panel = document.createElement("div");
  panel.className = "subfeed-sheet-panel";
  panel.tabIndex = -1;
  for (const item of items) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "subfeed-sheet-item";
    btn.dataset.action = item.action;
    if (item.pressed !== undefined) {
      btn.setAttribute("aria-pressed", String(item.pressed));
    }
    btn.textContent = item.label;
    btn.addEventListener("click", () => {
      closeVideoContextMenu();
      if (item.action === "like") allowAndClick(findVideoLikeButton());
      if (item.action === "dislike") findVideoDislikeButton()?.click();
      if (item.action === "more") {
        openVideoOverflowMenu(document.querySelector(VIDEO_OVERFLOW));
      }
    });
    panel.append(btn);
  }

  sheet.append(scrim, panel);
  document.documentElement.append(sheet);
  videoSheet = sheet;
  panel.focus();
}

let containerDislikeCleanup = null;
function markContainerHasDislike(container) {
  if (containerDislikeCleanup) {
    containerDislikeCleanup();
    containerDislikeCleanup = null;
  }
  container.setAttribute("data-subfeed-has-dislike", "");
  const cleanup = () => {
    obs.disconnect();
    container.removeAttribute("data-subfeed-has-dislike");
    if (containerDislikeCleanup === cleanup) containerDislikeCleanup = null;
  };
  const obs = new MutationObserver(() => {
    if (
      !container.isConnected ||
      container.hidden ||
      !container.querySelector(".subfeed-injected-dislike")
    ) {
      cleanup();
    }
  });
  obs.observe(container, {
    attributes: true,
    attributeFilter: ["hidden"],
    childList: true,
    subtree: true,
  });
  containerDislikeCleanup = cleanup;
}

function clearOverflowInject() {
  if (overflowInjectCleanup) {
    overflowInjectCleanup();
    overflowInjectCleanup = null;
  }
}

function watchVideoOverflowSheet() {
  clearOverflowInject();

  let done = false;
  let observer = null;
  let timeout = 0;
  const stop = () => {
    if (done) return;
    done = true;
    observer?.disconnect();
    clearTimeout(timeout);
    overflowInjectCleanup = null;
  };
  overflowInjectCleanup = stop;

  const tryInjectDislike = () => {
    if (done) return;
    const container = openYouTubeMenuContainer();
    if (!container) return;
    const items = collectMenuItems(container);
    if (!items.some((i) => i.text || i.ariaLabel)) return;
    stop();
    const dislikeBtn = findVideoDislikeButton();
    if (
      !needsDislikeInSheet({
        hasDislikeButton: Boolean(dislikeBtn),
        existingLabels: items.flatMap((i) => [i.text, i.ariaLabel]),
      })
    ) {
      if (!container.querySelector(".subfeed-injected-dislike")) {
        container.removeAttribute("data-subfeed-has-dislike");
      }
      return;
    }
    if (container.querySelector(".subfeed-injected-dislike")) {
      container.setAttribute("data-subfeed-has-dislike", "");
      return;
    }
    const list =
      container.querySelector("yt-list-view-model, .menu-content") ??
      items[0].clickTarget.closest(`${MENU_ITEM_SELECTOR}, ytm-menu-item`)
        ?.parentElement;
    if (!list) return;
    const disliked = dislikeBtn.getAttribute("aria-pressed") === "true";
    const entry = document.createElement("button");
    entry.type = "button";
    entry.className = "subfeed-injected-dislike";
    entry.setAttribute("role", "menuitem");
    entry.setAttribute("aria-pressed", String(disliked));
    entry.textContent = disliked ? "低く評価を取り消す" : "低く評価";
    entry.addEventListener("click", (event) => {
      event.stopPropagation();
      closeYouTubeMenu(container);
      findVideoDislikeButton()?.click();
    });
    list.prepend(entry);
    markContainerHasDislike(container);
  };

  observer = new MutationObserver(tryInjectDislike);
  if (document.body) {
    observer.observe(document.body, {
      subtree: true,
      childList: true,
      attributes: true,
      attributeFilter: ["hidden"],
    });
  }
  timeout = setTimeout(stop, 1000);
  return tryInjectDislike;
}

function openVideoOverflowMenu(button) {
  if (!button) return;
  const tryInjectDislike = watchVideoOverflowSheet();
  allowAndClick(button);
  tryInjectDislike();
}

function cancelActivePress() {
  if (!activePress) return;
  clearTimeout(activePress.timer);
  activePress.cancelled = true;
  activePress = null;
}

window.addEventListener(
  "pointerdown",
  (event) => {
    if (!event.isPrimary) return;
    if (event.pointerType === "mouse" && event.button !== 0) return;
    cancelActivePress();
    const info = describePressTarget(event.target);
    if (info.kind === "none" || info.kind === "passthrough") return;
    const press = {
      pointerId: event.pointerId,
      startX: event.clientX,
      startY: event.clientY,
      target: event.target,
      kind: info.kind,
      comment: info.comment,
      trigger: info.trigger,
      moved: false,
      cancelled: false,
      longPressed: false,
      timer: 0,
    };
    press.timer = setTimeout(() => {
      if (activePress !== press || press.moved || press.cancelled) return;
      press.longPressed = true;
      armSuppressClick(press.target);
      const outcome = pressOutcome({
        targetKind: press.kind,
        longPressed: true,
        moved: false,
        cancelled: false,
      });
      if (outcome === "open-comment-menu") {
        openCommentContextMenu(press.comment);
      } else if (outcome === "open-video-menu") {
        openVideoContextMenu();
      } else if (outcome === "open-video-overflow") {
        openVideoOverflowMenu(press.trigger);
      }
    }, LONG_PRESS_MS);
    activePress = press;
  },
  { capture: true, passive: true }
);

window.addEventListener(
  "pointermove",
  (event) => {
    if (!activePress || activePress.pointerId !== event.pointerId) return;
    if (
      movedTooFar({
        startX: activePress.startX,
        startY: activePress.startY,
        x: event.clientX,
        y: event.clientY,
      })
    ) {
      activePress.moved = true;
      clearTimeout(activePress.timer);
    }
  },
  { capture: true, passive: true }
);

window.addEventListener(
  "pointerup",
  (event) => {
    if (!activePress || activePress.pointerId !== event.pointerId) return;
    clearTimeout(activePress.timer);
    if (activePress.longPressed) {
      armSuppressClick(activePress.target);
    }
    activePress = null;
  },
  { capture: true, passive: true }
);

window.addEventListener("pointercancel", cancelActivePress, {
  capture: true,
  passive: true,
});
window.addEventListener("scroll", cancelActivePress, {
  capture: true,
  passive: true,
});

window.addEventListener(
  "contextmenu",
  (event) => {
    const info = describePressTarget(event.target);
    if (
      (info.kind !== "none" && info.kind !== "passthrough") ||
      (suppressClick && Date.now() < suppressClick.until)
    ) {
      event.preventDefault();
      event.stopImmediatePropagation();
    }
  },
  { capture: true }
);

window.addEventListener(
  "click",
  (event) => {
    if (
      bypassClickTarget &&
      (event.target === bypassClickTarget ||
        bypassClickTarget.contains(event.target))
    ) {
      return;
    }
    if (isSuppressedClick(event.target)) {
      event.preventDefault();
      event.stopImmediatePropagation();
      return;
    }
    const info = describePressTarget(event.target);
    const outcome = pressOutcome({
      targetKind: info.kind,
      longPressed: false,
      moved: false,
      cancelled: false,
    });
    if (outcome === "comment-like") {
      event.preventDefault();
      event.stopImmediatePropagation();
      triggerCommentLike(info.comment);
    } else if (outcome === "comment-reply") {
      event.preventDefault();
      event.stopImmediatePropagation();
      triggerCommentReply(info.comment);
    } else if (outcome === "suppress") {
      event.preventDefault();
      event.stopImmediatePropagation();
    } else if (outcome === "watch-video-overflow") {
      watchVideoOverflowSheet();
    } else if (info.kind === "comment-menu-button") {
      clearSilentMenu();
    }
  },
  { capture: true }
);

window.addEventListener("keydown", (event) => {
  if (event.key === "Escape" && videoSheet) {
    event.preventDefault();
    closeVideoContextMenu();
  }
});

window.addEventListener("popstate", () => {
  closeVideoContextMenu();
  cancelActivePress();
});
