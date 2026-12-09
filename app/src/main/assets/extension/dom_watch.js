// Pure filtering and diff helpers for DOM observers in youtube.js and feed.js.
// Keeps high-frequency playback ticks and unrelated DOM churn from triggering forced reflows.

/** Whether a batch of mutated attribute names requires re-evaluating page inert hold. */
function needsHoldCheck(attrs) {
  for (const name of attrs) {
    if (name === "inert" || name === "engagement-panel-open") return true;
  }
  return false;
}

/** Whether a batch of mutated attribute names requires re-evaluating stage layout/icons. */
function needsStageCheck({ attrs, stageActive }) {
  for (const name of attrs) {
    if (name === "engagement-panel-open") return true;
    if (stageActive && name === "aria-pressed") return true;
  }
  return false;
}

/**
 * Returns only the `[cssVarName, cssValue]` pairs whose numeric pixel value changed between
 * `prev` and `next`, avoiding redundant root CSS custom property writes.
 */
function diffStageProps(prev, next) {
  const updates = [];
  for (const [name, value] of Object.entries(next)) {
    if (!prev || prev[name] !== value) {
      updates.push([`--stage-${name}`, `${value}px`]);
    }
  }
  return updates;
}

/**
 * Whether a DOM mutation inside the video player is high-frequency playback noise
 * (e.g. timer ticks, progress bar updates, or live caption segments).
 */
function isPlaybackNoiseTarget({ inPlayer, inPlayerChrome, isCharacterData }) {
  return Boolean(inPlayerChrome || (inPlayer && isCharacterData));
}

/**
 * Whether a feed-page DOM mutation can change the geometry of `[data-video-host-keep]` elements.
 * Pure text updates or changes outside kept elements are skipped to avoid forced reflows.
 */
function isKeepMutationRelevant({
  type,
  attributeName,
  touchesWatched,
  addsOrRemovesKeep,
  addsOrRemovesElement,
}) {
  if (type === "attributes") {
    if (attributeName === "data-video-host-keep") return true;
    return Boolean(touchesWatched);
  }
  if (type === "childList") {
    if (addsOrRemovesKeep) return true;
    return Boolean(touchesWatched && addsOrRemovesElement);
  }
  return false;
}

// Node, for the tests. A content script has no module.
if (typeof module === "object") {
  module.exports = {
    needsHoldCheck,
    needsStageCheck,
    diffStageProps,
    isPlaybackNoiseTarget,
    isKeepMutationRelevant,
  };
}
