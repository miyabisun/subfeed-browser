const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
  closesInvitation,
  isCloseLabel,
  isAppInviteControl,
} = require("../../main/assets/extension/invitation.js");

test("closes a dialog that only invited to the app", () => {
  assert.equal(closesInvitation({ invites: true, closes: 1, others: 0 }), true);
});

test("leaves a dialog that offers something else, as a sign-in", () => {
  assert.equal(
    closesInvitation({ invites: true, closes: 0, others: 2 }),
    false
  );
  assert.equal(
    closesInvitation({ invites: true, closes: 1, others: 1 }),
    false
  );
});

test("leaves a dialog that is no invitation", () => {
  assert.equal(
    closesInvitation({ invites: false, closes: 1, others: 0 }),
    false
  );
});

test("presses nothing where there is no way to close", () => {
  assert.equal(
    closesInvitation({ invites: true, closes: 0, others: 0 }),
    false
  );
});

test("recognises close button labels in Japanese and English", () => {
  assert.equal(isCloseLabel("閉じる"), true);
  assert.equal(isCloseLabel("ダイアログを閉じる"), true);
  assert.equal(isCloseLabel("Close"), true);
  assert.equal(isCloseLabel("Close dialog"), true);
  assert.equal(isCloseLabel("Dismiss"), true);
  assert.equal(isCloseLabel("キャンセル"), false);
  assert.equal(isCloseLabel("ログイン"), false);
  assert.equal(isCloseLabel(""), false);
});

test("recognises both app-scheme links and marked open-app controls as invitations", () => {
  assert.equal(
    isAppInviteControl({
      href: "intent://www.youtube.com/watch?v=abc#Intent;scheme=vnd.youtube;end",
      openApp: false,
    }),
    true
  );
  assert.equal(
    isAppInviteControl({ href: "vnd.youtube:abc", openApp: false }),
    true
  );
  assert.equal(isAppInviteControl({ href: "", openApp: true }), true);
  assert.equal(
    isAppInviteControl({
      href: "https://accounts.google.com/",
      openApp: false,
    }),
    false
  );
});
