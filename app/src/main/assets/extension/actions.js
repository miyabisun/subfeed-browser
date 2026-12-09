// Video and comment action controls on m.youtube.com:
// - Normal tap on like toggles like directly, and normal tap on reply opens the reply composer.
// - Dislike is hidden from the normal view and kept inside the context/overflow menu.
// - Explicit menu/overflow buttons open their menu on normal tap (and long press);
//   comment body taps are suppressed and open the comment menu on long press.
// What is decided here touches nothing; youtube.js reads the page and handles events.

const LONG_PRESS_MS = 450;
const LONG_PRESS_MOVE_PX = 10;

const DISLIKE_LABEL = /(低く評価|低評価|\bdislikes?\b)/i;
const LIKE_LABEL =
  /(高く評価|高評価|\bunlikes?\b|\bremove\s+like\b|\blikes?\b)/i;
const REPLY_LABEL = /^\s*(返信(する)?|reply(\s+to\b.*)?)\s*$/i;

/** Whether a label describes a dislike (or remove-dislike) action. */
function isDislikeLabel(label) {
  return DISLIKE_LABEL.test(label ?? "");
}

/** Whether a label describes a like (or remove-like) action, excluding dislike. */
function isLikeLabel(label) {
  const text = label ?? "";
  if (DISLIKE_LABEL.test(text)) return false;
  return LIKE_LABEL.test(text);
}

/** Whether a label describes a reply action. */
function isReplyLabel(label) {
  return REPLY_LABEL.test(label ?? "");
}

/**
 * Classifies what kind of control a press started on.
 * Links and expand buttons inside a comment keep their normal tap behavior.
 */
function classifyPressTarget({
  inComment,
  isCommentLink,
  isCommentExpand,
  isCommentLike,
  isCommentReply,
  isCommentMenuButton,
  isCommentMenu,
  isVideoLike,
  isVideoOverflow,
}) {
  if (inComment) {
    if (isCommentLink || isCommentExpand) return "passthrough";
    if (isCommentLike) return "comment-like";
    if (isCommentReply) return "comment-reply";
    if (isCommentMenuButton) return "comment-menu-button";
    if (isCommentMenu) return "comment-menu";
  }
  if (isVideoLike) return "video-like";
  if (isVideoOverflow) return "video-overflow";
  return "none";
}

/** Whether pointer movement exceeded the long-press tolerance (scroll/drag). */
function movedTooFar({ startX, startY, x, y }) {
  return Math.hypot(x - startX, y - startY) > LONG_PRESS_MOVE_PX;
}

/**
 * Decides the action for a gesture given its target kind and press state.
 *
 * Returns one of:
 * - "ignore": gesture was cancelled or turned into a scroll.
 * - "passthrough": let YouTube handle the tap normally.
 * - "suppress": swallow a normal tap so the context menu does not open.
 * - "comment-like": trigger a direct 1-tap comment like without showing the menu.
 * - "comment-reply": trigger a direct 1-tap comment reply composer without showing the menu.
 * - "open-comment-menu": open YouTube's comment context menu.
 * - "open-video-menu": open the video context menu (like / dislike / more).
 * - "open-video-overflow": open YouTube's video overflow menu (with dislike ensured).
 * - "watch-video-overflow": let YouTube open its video overflow menu and ensure dislike is inserted.
 */
function pressOutcome({ targetKind, longPressed, moved, cancelled }) {
  if (cancelled || moved) return "ignore";
  if (longPressed) {
    if (
      targetKind === "comment-like" ||
      targetKind === "comment-reply" ||
      targetKind === "comment-menu-button" ||
      targetKind === "comment-menu"
    ) {
      return "open-comment-menu";
    }
    if (targetKind === "video-like") return "open-video-menu";
    if (targetKind === "video-overflow") return "open-video-overflow";
    return "ignore";
  }
  if (targetKind === "comment-like") return "comment-like";
  if (targetKind === "comment-reply") return "comment-reply";
  if (targetKind === "comment-menu") return "suppress";
  if (targetKind === "video-overflow") return "watch-video-overflow";
  return "passthrough";
}

/**
 * Finds the index of the "like" item in a comment context menu, or -1 if absent.
 * Prefers explicit Japanese/English labels; falls back to the first enabled toggle item
 * when at least two toggle items ([like, dislike]) are present for other locales.
 */
function findCommentLikeMenuIndex(items) {
  for (let i = 0; i < items.length; i++) {
    const item = items[i];
    if (item.disabled) continue;
    if (isLikeLabel(item.text) || isLikeLabel(item.ariaLabel)) return i;
  }
  const toggles = items
    .map((item, index) => ({ item, index }))
    .filter(({ item }) => item.isToggle);
  if (toggles.length >= 2) {
    const first = toggles[0];
    if (
      !first.item.disabled &&
      !isDislikeLabel(first.item.text) &&
      !isDislikeLabel(first.item.ariaLabel)
    ) {
      return first.index;
    }
  }
  return -1;
}

/**
 * Finds the index of the "reply" item in a comment context menu, or -1 if absent.
 * Never guesses by position so destructive items like delete or report cannot be triggered.
 */
function findCommentReplyMenuIndex(items) {
  for (let i = 0; i < items.length; i++) {
    const item = items[i];
    if (item.disabled) continue;
    if (isReplyLabel(item.text) || isReplyLabel(item.ariaLabel)) return i;
  }
  return -1;
}

/** Builds the items for the long-press video context menu. */
function videoMenuItems({ hasLike, liked, hasDislike, disliked, hasMore }) {
  const items = [];
  if (hasLike) {
    items.push({
      action: "like",
      label: liked ? "高く評価を取り消す" : "高く評価",
      pressed: Boolean(liked),
    });
  }
  if (hasDislike) {
    items.push({
      action: "dislike",
      label: disliked ? "低く評価を取り消す" : "低く評価",
      pressed: Boolean(disliked),
    });
  }
  if (hasMore) {
    items.push({
      action: "more",
      label: "その他の操作",
    });
  }
  return items;
}

/** Whether YouTube's video overflow sheet needs a dislike entry inserted. */
function needsDislikeInSheet({ hasDislikeButton, existingLabels }) {
  if (!hasDislikeButton) return false;
  return !existingLabels.some((label) => isDislikeLabel(label));
}

// Node, for the tests. A content script has no module.
if (typeof module === "object") {
  module.exports = {
    LONG_PRESS_MS,
    LONG_PRESS_MOVE_PX,
    isLikeLabel,
    isDislikeLabel,
    isReplyLabel,
    classifyPressTarget,
    movedTooFar,
    pressOutcome,
    findCommentLikeMenuIndex,
    findCommentReplyMenuIndex,
    videoMenuItems,
    needsDislikeInSheet,
  };
}
