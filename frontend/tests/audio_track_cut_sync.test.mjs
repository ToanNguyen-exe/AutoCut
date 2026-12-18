import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import * as audioWaveform from "../src/lib/audioWaveform.ts";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");

test("sliceSegmentWaveformBars splits source waveform cleanly across cut segment boundaries", () => {
  assert.equal(
    typeof audioWaveform.sliceSegmentWaveformBars,
    "function",
    "audioWaveform.ts must export sliceSegmentWaveformBars"
  );

  // Build 100 distinct source bars [1, 2, ..., 100] over 100s
  const sourceBars = Array.from({ length: 100 }, (_, i) => i + 1);

  const leftSlice = audioWaveform.sliceSegmentWaveformBars({
    sourceBars,
    segStart: 0,
    segEnd: 50,
    totalDuration: 100,
    targetTotalBars: 100,
  });
  const rightSlice = audioWaveform.sliceSegmentWaveformBars({
    sourceBars,
    segStart: 50,
    segEnd: 100,
    totalDuration: 100,
    targetTotalBars: 100,
  });

  assert.equal(leftSlice.length, 50);
  assert.equal(rightSlice.length, 50);
  assert.ok(leftSlice.every((b) => b.height <= 50), "Left cut must only sample first-half amplitudes");
  assert.ok(rightSlice.every((b) => b.height >= 51), "Right cut must only sample second-half amplitudes");
  assert.ok(leftSlice[0].timeSec >= 0 && leftSlice[leftSlice.length - 1].timeSec < 50);
  assert.ok(rightSlice[0].timeSec >= 50 && rightSlice[rightSlice.length - 1].timeSec <= 100);
});

test("sliceSegmentWaveformBars handles narrow segments gracefully with minimum readable bars", () => {
  const sourceBars = Array.from({ length: 96 }, () => 60);
  const tiny = audioWaveform.sliceSegmentWaveformBars({
    sourceBars,
    segStart: 10,
    segEnd: 10.5,
    totalDuration: 300,
    targetTotalBars: 96,
  });
  assert.ok(tiny.length >= 2, "Even very short segments must produce >= 2 visible waveform bars");
});

test("StudioTimeline.tsx slices Track 2 Audio Waveform per segment and mirrors deletedGaps cutouts", () => {
  const timelineSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/StudioTimeline.tsx"),
    "utf-8"
  );

  const track2Start = timelineSrc.indexOf("Track 2: Âm thanh");
  assert.ok(track2Start > 0, "Track 2 comment marker must exist");
  const track2Section = timelineSrc.slice(track2Start);

  assert.ok(
    track2Section.includes("sliceSegmentWaveformBars"),
    "Track 2 must slice waveform bars using sliceSegmentWaveformBars per segment"
  );
  assert.ok(
    track2Section.includes("segments.map"),
    "Track 2 must render an independent audio clip container per segment"
  );
  assert.ok(
    track2Section.includes("deletedGaps.map"),
    "Track 2 must visually mirror deletedGaps cutouts when manual or AI delete occurs"
  );
});
