const test = require("node:test");
const assert = require("node:assert/strict");
const {
  needsHoldCheck,
  needsStageCheck,
  diffStageProps,
  isPlaybackNoiseTarget,
  isKeepMutationRelevant,
} = require("../../main/assets/extension/dom_watch.js");

test("triggers hold check only for inert or engagement-panel-open attributes", () => {
  assert.equal(needsHoldCheck(["aria-pressed"]), false);
  assert.equal(needsHoldCheck(["inert"]), true);
  assert.equal(needsHoldCheck(["engagement-panel-open"]), true);
  assert.equal(needsHoldCheck(["aria-pressed", "inert"]), true);
  assert.equal(needsHoldCheck([]), false);
});

test("triggers stage check for engagement-panel-open or aria-pressed while staged", () => {
  assert.equal(
    needsStageCheck({ attrs: ["aria-pressed"], stageActive: false }),
    false
  );
  assert.equal(
    needsStageCheck({ attrs: ["aria-pressed"], stageActive: true }),
    true
  );
  assert.equal(
    needsStageCheck({ attrs: ["engagement-panel-open"], stageActive: false }),
    true
  );
  assert.equal(needsStageCheck({ attrs: ["inert"], stageActive: true }), false);
});

test("diffs stage CSS properties and skips unchanged writes", () => {
  const first = { left: 0, top: 10, width: 100, height: 56 };
  assert.deepEqual(diffStageProps(null, first), [
    ["--stage-left", "0px"],
    ["--stage-top", "10px"],
    ["--stage-width", "100px"],
    ["--stage-height", "56px"],
  ]);
  assert.deepEqual(diffStageProps(first, { ...first }), []);
  assert.deepEqual(diffStageProps(first, { ...first, width: 80, top: 20 }), [
    ["--stage-top", "20px"],
    ["--stage-width", "80px"],
  ]);
});

test("identifies high-frequency playback timer and caption mutations as noise", () => {
  assert.equal(
    isPlaybackNoiseTarget({
      inPlayer: true,
      inPlayerChrome: false,
      isCharacterData: true,
    }),
    true
  );
  assert.equal(
    isPlaybackNoiseTarget({
      inPlayer: true,
      inPlayerChrome: true,
      isCharacterData: false,
    }),
    true
  );
  assert.equal(
    isPlaybackNoiseTarget({
      inPlayer: true,
      inPlayerChrome: false,
      isCharacterData: false,
    }),
    false
  );
  assert.equal(
    isPlaybackNoiseTarget({
      inPlayer: false,
      inPlayerChrome: false,
      isCharacterData: true,
    }),
    false
  );
});

test("filters feed.js mutations to those that can affect kept headers", () => {
  assert.equal(
    isKeepMutationRelevant({
      type: "attributes",
      attributeName: "data-video-host-keep",
      touchesWatched: false,
      addsOrRemovesKeep: false,
      addsOrRemovesElement: false,
    }),
    true
  );
  assert.equal(
    isKeepMutationRelevant({
      type: "attributes",
      attributeName: "style",
      touchesWatched: true,
      addsOrRemovesKeep: false,
      addsOrRemovesElement: false,
    }),
    true
  );
  assert.equal(
    isKeepMutationRelevant({
      type: "attributes",
      attributeName: "class",
      touchesWatched: false,
      addsOrRemovesKeep: false,
      addsOrRemovesElement: false,
    }),
    false
  );
  assert.equal(
    isKeepMutationRelevant({
      type: "childList",
      attributeName: null,
      touchesWatched: true,
      addsOrRemovesKeep: false,
      addsOrRemovesElement: true,
    }),
    true
  );
  assert.equal(
    isKeepMutationRelevant({
      type: "childList",
      attributeName: null,
      touchesWatched: true,
      addsOrRemovesKeep: false,
      addsOrRemovesElement: false,
    }),
    false
  );
  assert.equal(
    isKeepMutationRelevant({
      type: "childList",
      attributeName: null,
      touchesWatched: false,
      addsOrRemovesKeep: true,
      addsOrRemovesElement: true,
    }),
    true
  );
  assert.equal(
    isKeepMutationRelevant({
      type: "childList",
      attributeName: null,
      touchesWatched: false,
      addsOrRemovesKeep: false,
      addsOrRemovesElement: true,
    }),
    false
  );
});
