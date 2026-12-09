const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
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
} = require("../../main/assets/extension/actions.js");

test("recognizes like and unlike labels in Japanese and English without matching dislike", () => {
  for (const label of [
    "高く評価",
    "高評価",
    "高く評価を取り消す",
    "高評価を取り消す",
    "高く評価を削除",
    "他 123 人もこの動画を高く評価しました",
    "Like",
    "Like this video",
    "Remove like",
    "Unlike",
  ]) {
    assert.equal(isLikeLabel(label), true, label);
  }
  for (const label of [
    "",
    null,
    undefined,
    "低く評価",
    "低評価",
    "低く評価を取り消す",
    "この動画を低く評価する",
    "Dislike",
    "Remove dislike",
    "返信",
    "報告",
    "共有",
    "Reply",
    "Report",
  ]) {
    assert.equal(isLikeLabel(label), false, String(label));
  }
});

test("recognizes dislike and remove-dislike labels in Japanese and English", () => {
  for (const label of [
    "低く評価",
    "低評価",
    "低く評価を取り消す",
    "低評価を取り消す",
    "この動画を低く評価する",
    "Dislike",
    "Dislike this video",
    "Remove dislike",
  ]) {
    assert.equal(isDislikeLabel(label), true, label);
  }
  for (const label of [
    "",
    null,
    undefined,
    "高く評価",
    "Like",
    "共有",
    "報告",
  ]) {
    assert.equal(isDislikeLabel(label), false, String(label));
  }
});

test("recognizes reply labels in Japanese and English without matching other actions", () => {
  for (const label of [
    "返信",
    "返信する",
    "  返信  ",
    "Reply",
    "Reply to comment",
    "Reply to @user",
  ]) {
    assert.equal(isReplyLabel(label), true, label);
  }
  for (const label of [
    "",
    null,
    undefined,
    "3 件の返信",
    "返信を表示",
    "View replies",
    "高く評価",
    "低く評価",
    "削除",
    "報告",
    "キャンセル",
    "Report",
    "Delete",
  ]) {
    assert.equal(isReplyLabel(label), false, String(label));
  }
});

test("classifies comment and video press targets with links, expand, and menu buttons preserved", () => {
  const base = {
    inComment: false,
    isCommentLink: false,
    isCommentExpand: false,
    isCommentLike: false,
    isCommentReply: false,
    isCommentMenuButton: false,
    isCommentMenu: false,
    isVideoLike: false,
    isVideoOverflow: false,
  };
  assert.equal(
    classifyPressTarget({ ...base, inComment: true, isCommentLink: true }),
    "passthrough"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: true,
      isCommentExpand: true,
      isCommentMenu: true,
    }),
    "passthrough"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: true,
      isCommentLike: true,
      isCommentMenu: true,
    }),
    "comment-like"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: true,
      isCommentReply: true,
      isCommentMenu: true,
    }),
    "comment-reply"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: false,
      isCommentReply: true,
    }),
    "none"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: true,
      isCommentLink: true,
      isCommentMenuButton: true,
    }),
    "passthrough"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: true,
      isCommentMenuButton: true,
      isCommentMenu: true,
    }),
    "comment-menu-button"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: true,
      isCommentMenuButton: true,
      isCommentMenu: false,
    }),
    "comment-menu-button"
  );
  assert.equal(
    classifyPressTarget({
      ...base,
      inComment: false,
      isCommentMenuButton: true,
    }),
    "none"
  );
  assert.equal(
    classifyPressTarget({ ...base, inComment: true, isCommentMenu: true }),
    "comment-menu"
  );
  assert.equal(
    classifyPressTarget({ ...base, isVideoLike: true }),
    "video-like"
  );
  assert.equal(
    classifyPressTarget({ ...base, isVideoOverflow: true }),
    "video-overflow"
  );
  assert.equal(classifyPressTarget(base), "none");
});

test("detects pointer movement beyond the long-press tolerance", () => {
  assert.equal(
    movedTooFar({ startX: 100, startY: 200, x: 100, y: 200 }),
    false
  );
  assert.equal(
    movedTooFar({
      startX: 100,
      startY: 200,
      x: 100 + LONG_PRESS_MOVE_PX,
      y: 200,
    }),
    false
  );
  assert.equal(
    movedTooFar({
      startX: 100,
      startY: 200,
      x: 100 + LONG_PRESS_MOVE_PX + 1,
      y: 200,
    }),
    true
  );
  assert.equal(movedTooFar({ startX: 100, startY: 200, x: 108, y: 208 }), true);
  assert.ok(LONG_PRESS_MS >= 350 && LONG_PRESS_MS <= 600);
});

test("decides tap vs long-press outcomes for video and comment controls", () => {
  // Comment like area: tap triggers direct like, long-press opens context menu.
  assert.equal(
    pressOutcome({
      targetKind: "comment-like",
      longPressed: false,
      moved: false,
      cancelled: false,
    }),
    "comment-like"
  );
  assert.equal(
    pressOutcome({
      targetKind: "comment-like",
      longPressed: true,
      moved: false,
      cancelled: false,
    }),
    "open-comment-menu"
  );

  // Comment reply icon: tap triggers direct reply composer, long-press opens context menu.
  assert.equal(
    pressOutcome({
      targetKind: "comment-reply",
      longPressed: false,
      moved: false,
      cancelled: false,
    }),
    "comment-reply"
  );
  assert.equal(
    pressOutcome({
      targetKind: "comment-reply",
      longPressed: true,
      moved: false,
      cancelled: false,
    }),
    "open-comment-menu"
  );
  assert.equal(
    pressOutcome({
      targetKind: "comment-reply",
      longPressed: false,
      moved: true,
      cancelled: false,
    }),
    "ignore"
  );

  // Comment explicit menu button: tap opens menu normally, long-press also opens menu.
  assert.equal(
    pressOutcome({
      targetKind: "comment-menu-button",
      longPressed: false,
      moved: false,
      cancelled: false,
    }),
    "passthrough"
  );
  assert.equal(
    pressOutcome({
      targetKind: "comment-menu-button",
      longPressed: true,
      moved: false,
      cancelled: false,
    }),
    "open-comment-menu"
  );

  // Comment body: tap is suppressed, long-press opens context menu.
  assert.equal(
    pressOutcome({
      targetKind: "comment-menu",
      longPressed: false,
      moved: false,
      cancelled: false,
    }),
    "suppress"
  );
  assert.equal(
    pressOutcome({
      targetKind: "comment-menu",
      longPressed: true,
      moved: false,
      cancelled: false,
    }),
    "open-comment-menu"
  );

  // Video like button: tap passes through for direct 1-tap like, long-press opens video menu.
  assert.equal(
    pressOutcome({
      targetKind: "video-like",
      longPressed: false,
      moved: false,
      cancelled: false,
    }),
    "passthrough"
  );
  assert.equal(
    pressOutcome({
      targetKind: "video-like",
      longPressed: true,
      moved: false,
      cancelled: false,
    }),
    "open-video-menu"
  );

  // Video overflow button: tap passes through while ensuring dislike in sheet, long-press opens it too.
  assert.equal(
    pressOutcome({
      targetKind: "video-overflow",
      longPressed: false,
      moved: false,
      cancelled: false,
    }),
    "watch-video-overflow"
  );
  assert.equal(
    pressOutcome({
      targetKind: "video-overflow",
      longPressed: true,
      moved: false,
      cancelled: false,
    }),
    "open-video-overflow"
  );

  // Scroll movement or cancellation ignores the gesture.
  assert.equal(
    pressOutcome({
      targetKind: "comment-like",
      longPressed: false,
      moved: true,
      cancelled: false,
    }),
    "ignore"
  );
  assert.equal(
    pressOutcome({
      targetKind: "comment-menu",
      longPressed: true,
      moved: false,
      cancelled: true,
    }),
    "ignore"
  );
  assert.equal(
    pressOutcome({
      targetKind: "comment-menu-button",
      longPressed: false,
      moved: true,
      cancelled: false,
    }),
    "ignore"
  );
  assert.equal(
    pressOutcome({
      targetKind: "video-overflow",
      longPressed: false,
      moved: false,
      cancelled: true,
    }),
    "ignore"
  );
});

test("finds the comment like item in Japanese, English, and toggle-pair fallback menus", () => {
  assert.equal(
    findCommentLikeMenuIndex([
      { text: "高く評価", isToggle: true },
      { text: "低く評価", isToggle: true },
      { text: "返信", isToggle: false },
      { text: "報告", isToggle: false },
    ]),
    0
  );
  assert.equal(
    findCommentLikeMenuIndex([
      { text: "高く評価を取り消す", isToggle: true },
      { text: "低く評価", isToggle: true },
      { text: "返信", isToggle: false },
    ]),
    0
  );
  assert.equal(
    findCommentLikeMenuIndex([
      { text: "Reply", isToggle: false },
      { text: "Remove like", isToggle: true },
      { text: "Dislike", isToggle: true },
    ]),
    1
  );
  // Non-Japanese/English locale fallback: two toggle items [like, dislike].
  assert.equal(
    findCommentLikeMenuIndex([
      { text: "J'aime", isToggle: true },
      { text: "Je n'aime pas", isToggle: true },
      { text: "Répondre", isToggle: false },
    ]),
    0
  );
  // Does not pick dislike or report when no like item exists.
  assert.equal(
    findCommentLikeMenuIndex([
      { text: "低く評価", isToggle: true },
      { text: "報告", isToggle: false },
    ]),
    -1
  );
  assert.equal(
    findCommentLikeMenuIndex([
      { text: "高く評価", isToggle: true, disabled: true },
      { text: "低く評価", isToggle: true },
    ]),
    -1
  );
});

test("finds the comment reply item in Japanese and English without guessing unsafe actions", () => {
  assert.equal(
    findCommentReplyMenuIndex([
      { text: "返信", isToggle: false },
      { text: "高評価", isToggle: true },
      { text: "低評価", isToggle: true },
      { text: "削除", isToggle: false },
      { text: "キャンセル", isToggle: false },
    ]),
    0
  );
  assert.equal(
    findCommentReplyMenuIndex([
      { text: "Like", isToggle: true },
      { text: "Dislike", isToggle: true },
      { text: "Reply", isToggle: false },
      { text: "Report", isToggle: false },
    ]),
    2
  );
  assert.equal(
    findCommentReplyMenuIndex([
      { text: "", ariaLabel: "返信する", isToggle: false },
      { text: "削除", isToggle: false },
    ]),
    0
  );
  assert.equal(
    findCommentReplyMenuIndex([
      { text: "返信", isToggle: false, disabled: true },
      { text: "報告", isToggle: false },
    ]),
    -1
  );
  assert.equal(
    findCommentReplyMenuIndex([
      { text: "削除", isToggle: false },
      { text: "報告", isToggle: false },
      { text: "キャンセル", isToggle: false },
    ]),
    -1
  );
});

test("builds video context menu items from current like/dislike states", () => {
  assert.deepEqual(
    videoMenuItems({
      hasLike: true,
      liked: false,
      hasDislike: true,
      disliked: false,
      hasMore: false,
    }),
    [
      { action: "like", label: "高く評価", pressed: false },
      { action: "dislike", label: "低く評価", pressed: false },
    ]
  );
  assert.deepEqual(
    videoMenuItems({
      hasLike: true,
      liked: true,
      hasDislike: true,
      disliked: false,
      hasMore: true,
    }),
    [
      { action: "like", label: "高く評価を取り消す", pressed: true },
      { action: "dislike", label: "低く評価", pressed: false },
      { action: "more", label: "その他の操作" },
    ]
  );
  assert.deepEqual(
    videoMenuItems({
      hasLike: false,
      liked: false,
      hasDislike: true,
      disliked: true,
      hasMore: false,
    }),
    [{ action: "dislike", label: "低く評価を取り消す", pressed: true }]
  );
  assert.deepEqual(
    videoMenuItems({
      hasLike: false,
      liked: false,
      hasDislike: false,
      disliked: false,
      hasMore: false,
    }),
    []
  );
});

test("decides whether an overflow sheet needs a dislike entry inserted", () => {
  assert.equal(
    needsDislikeInSheet({
      hasDislikeButton: true,
      existingLabels: ["共有", "再生リストに保存", "報告"],
    }),
    true
  );
  assert.equal(
    needsDislikeInSheet({
      hasDislikeButton: true,
      existingLabels: ["低く評価", "共有", "報告"],
    }),
    false
  );
  assert.equal(
    needsDislikeInSheet({
      hasDislikeButton: false,
      existingLabels: ["共有", "報告"],
    }),
    false
  );
});
