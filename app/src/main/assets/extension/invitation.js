// YouTube greets a visitor who is not signed in with a dialog over the video that invites to
// its app. youtube.css takes the invitation out, as everywhere. What is decided here touches
// nothing; youtube.js reads the dialog and presses.

const INVITATION_CLOSE_LABEL =
  /^\s*(閉じる|ダイアログを閉じる|close(\s+dialog)?|dismiss)\s*$/i;
const APP_INVITE_SCHEME = /^(intent|vnd\.youtube):/i;

/** Whether a control's accessible label or text is an invitation close action. */
function isCloseLabel(label) {
  return INVITATION_CLOSE_LABEL.test(label ?? "");
}

/** Whether a control inside a dialog invites the user to open the YouTube app. */
function isAppInviteControl({ href, openApp }) {
  return Boolean(openApp) || APP_INVITE_SCHEME.test(href ?? "");
}

/**
 * Whether to close a dialog for the user: it was an invitation to the app, and with that gone
 * there is nothing left to do in it but to close it.
 *
 * - `invites`: the dialog holds a link or button that opens another app.
 * - `closes`: how many ways to close it show.
 * - `others`: how many other things to press show. A dialog that also offers to sign in, as the
 *   one a like brings up, has those.
 */
function closesInvitation({ invites, closes, others }) {
  return invites && closes > 0 && others === 0;
}

// Node, for the tests. A content script has no module.
if (typeof module === "object") {
  module.exports = { closesInvitation, isCloseLabel, isAppInviteControl };
}
