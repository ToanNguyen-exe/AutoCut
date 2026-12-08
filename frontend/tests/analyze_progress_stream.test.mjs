import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  createAnalyzeProgressId,
  mapClipServerProgressToOverall,
} from "../src/lib/analysisProgress.ts";
import {
  analyzeVideoBackend,
  analyzeVideoWithAutoSync,
  openAnalyzeProgressStream,
} from "../src/lib/api.ts";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");

test("createAnalyzeProgressId generates backend-safe IDs matching ^[a-zA-Z0-9-]{8,64}$", () => {
  const id1 = createAnalyzeProgressId();
  const id2 = createAnalyzeProgressId();
  assert.match(id1, /^[a-zA-Z0-9-]{8,64}$/);
  assert.match(id2, /^[a-zA-Z0-9-]{8,64}$/);
  assert.notEqual(id1, id2);
});

test("mapClipServerProgressToOverall scales clip progress cleanly into single and multi-clip ranges", () => {
  // Single clip [0, 96]: server whisper 50% (stageEnd 70) -> 48%, stageEnd 67.2%
  const single = mapClipServerProgressToOverall(50, { start: 0, end: 96, estimatedSec: 30 }, 70, "whisper");
  assert.equal(single.percent, 48);
  assert.equal(single.stageEnd, 67.2);

  // Multi-clip clip 2/2 [48, 96]: server whisper 50% (stageEnd 70) -> 48 + 24 = 72%, stageEnd = 48 + 33.6 = 81.6%
  const second = mapClipServerProgressToOverall(50, { start: 48, end: 96, estimatedSec: 30 }, 70, "whisper");
  assert.equal(second.percent, 72);
  assert.equal(second.stageEnd, 81.6);

  // Omitted stageEnd falls back to F10 stage bounds (refine -> 85)
  const fallbackEnd = mapClipServerProgressToOverall(75, { start: 0, end: 96, estimatedSec: 30 }, undefined, "refine");
  assert.equal(fallbackEnd.percent, 72);
  assert.equal(fallbackEnd.stageEnd, 81.6);
});

test("analyzeVideoBackend and analyzeVideoWithAutoSync forward progressId in POST /api/video/analyze", async () => {
  const seenBodies = [];
  const origFetch = globalThis.fetch;
  globalThis.fetch = async (_url, init) => {
    seenBodies.push(JSON.parse(init.body));
    return new Response(
      JSON.stringify({
        status: "SUCCESS",
        mode: "analyzed",
        segmentsData: { video: "a.mp4", lesson: "L1", mode: "analyzed", reviewed: false, segments: [{ id: "s1", start: 0, end: 10 }] },
        transcript: { video: "a.mp4", duration: 10, sentences: [] },
      }),
      { status: 200, headers: { "Content-Type": "application/json" } }
    );
  };

  try {
    const res = await analyzeVideoBackend({
      videoName: "a.mp4",
      lesson: "L1",
      duration: 10,
      progressId: "prog-test-123456",
    });
    assert.equal(res.source, "api");
    assert.equal(seenBodies[0].progressId, "prog-test-123456");

    const received = [];
    await analyzeVideoWithAutoSync({
      videoName: "a.mp4",
      lesson: "L1",
      duration: 10,
      progressId: "prog-sync-654321",
      analyzeFn: async (p) => {
        received.push(p.progressId);
        return {
          source: "api",
          status: 200,
          data: {
            status: "SUCCESS",
            mode: "analyzed",
            segmentsData: { video: "a.mp4", lesson: "L1", mode: "analyzed", reviewed: false, segments: [{ id: "s1", start: 0, end: 10 }] },
            transcript: { video: "a.mp4", duration: 10, sentences: [] },
          },
        };
      },
    });
    assert.deepEqual(received, ["prog-sync-654321"]);
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("openAnalyzeProgressStream parses SSE progress/done events and closes cleanly on done or cleanup", () => {
  const listeners = new Map();
  let openedUrl = "";
  let closeCount = 0;

  class MockEventSource {
    constructor(url) {
      openedUrl = url;
    }
    addEventListener(name, fn) {
      listeners.set(name, fn);
    }
    close() {
      closeCount += 1;
    }
  }

  const received = [];
  let doneCount = 0;
  const close = openAnalyzeProgressStream(
    "prog-sse-0001",
    {
      onProgress: (ev) => received.push(ev),
      onDone: () => {
        doneCount += 1;
      },
    },
    { EventSourceCtor: MockEventSource }
  );

  assert.match(openedUrl, /\/analyze-progress\/prog-sse-0001\/stream$/);
  listeners.get("progress")({
    data: JSON.stringify({
      status: "running",
      stage: "whisper",
      percent: 42.5,
      stageEnd: 70,
      message: "Đang bóc băng 12:00 / 28:00",
    }),
  });
  assert.equal(received.length, 1);
  assert.equal(received[0].stage, "whisper");
  assert.equal(received[0].percent, 42.5);
  assert.equal(received[0].stageEnd, 70);

  // Malformed JSON event must not throw
  listeners.get("progress")({ data: "{broken" });
  assert.equal(received.length, 1);

  // Done event closes EventSource automatically
  listeners.get("done")({
    data: JSON.stringify({ status: "done", stage: "done", percent: 100, stageEnd: 100, message: "Xong" }),
  });
  assert.equal(doneCount, 1);
  assert.equal(closeCount, 1);

  // Idempotent manual close does not double-close
  close();
  assert.equal(closeCount, 1);
});

test("page.tsx wires SSE progress stream into reportServerProgress and cleans up in finally + unmount", () => {
  const pageSrc = fs.readFileSync(path.join(FRONTEND_ROOT, "src/app/page.tsx"), "utf-8");
  assert.match(pageSrc, /openAnalyzeProgressStream\(/);
  assert.match(pageSrc, /reportServerProgress\(/);
  assert.match(pageSrc, /createAnalyzeProgressId\(/);
  assert.match(pageSrc, /mapClipServerProgressToOverall\(/);
  assert.match(pageSrc, /progressId:\s*clipProgressId/);
  assert.match(pageSrc, /activeProgressStreamCloseRef/);
});
