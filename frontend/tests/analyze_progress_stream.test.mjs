import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  computeHybridTargetPercent,
  createAnalyzeProgressId,
  mapClipServerProgressToOverall,
  mergeServerAnchor,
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

test("mergeServerAnchor preserves receivedAtMs on duplicate ticks so Sub-stage Creep never stalls", () => {
  const anchor1 = mergeServerAnchor(
    null,
    { stage: "segment", percent: 85.6, stageEnd: 94.08, message: "Đang phân đoạn" },
    1000
  );
  assert.equal(anchor1.receivedAtMs, 1000);

  // 5 giây sau nhận lại đúng cùng percent/stage/stageEnd -> phải giữ nguyên receivedAtMs=1000
  const anchor2 = mergeServerAnchor(
    anchor1,
    { stage: "segment", percent: 85.6, stageEnd: 94.08, message: "Đang phân đoạn" },
    6000
  );
  assert.equal(anchor2.receivedAtMs, 1000, "Không được reset receivedAtMs khi tiến độ chưa tăng");

  const t5 = computeHybridTargetPercent({
    serverPercent: anchor2.percent,
    serverStage: anchor2.stage,
    serverStageEnd: anchor2.stageEnd,
    sinceServerEventSec: (6000 - anchor2.receivedAtMs) / 1000,
    previousTarget: 85.6,
  });
  const t10 = computeHybridTargetPercent({
    serverPercent: anchor2.percent,
    serverStage: anchor2.stage,
    serverStageEnd: anchor2.stageEnd,
    sinceServerEventSec: (11000 - anchor2.receivedAtMs) / 1000,
    previousTarget: t5,
  });
  assert.ok(t10 > t5, `Sub-stage creep phải tiếp tục bò mượt thay vì đóng băng (${t5} -> ${t10})`);

  // Khi percent thực sự tăng -> cập nhật receivedAtMs sang mốc mới
  const anchor3 = mergeServerAnchor(
    anchor2,
    { stage: "segment", percent: 91.0, stageEnd: 94.08, message: "Đang lưu" },
    12000
  );
  assert.equal(anchor3.receivedAtMs, 12000);
  assert.equal(anchor3.percent, 91.0);
});

test("analyzeVideoBackend and analyzeVideoWithAutoSync forward progressId and rotate session on auto-sync retry", async () => {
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

    // Auto-sync retry: attempt 1 fails with EMPTY_TRANSCRIPT -> upload -> attempt 2 rotates progressId & notifies SSE
    const events = [];
    let attempt = 0;
    let idSeq = 0;
    const syncRes = await analyzeVideoWithAutoSync({
      videoName: "a.mp4",
      lesson: "L1",
      duration: 10,
      createProgressId: () => `prog-attempt-000${++idSeq}`,
      onProgressSession: (pid) => events.push(`sse:${pid}`),
      getLocalBlob: async () => new Blob(["video-bytes"], { type: "video/mp4" }),
      uploadFn: async () => ({ source: "api", data: { sha256: "a".repeat(64), cloud_url: "/api/video/stream/" + "a".repeat(64) } }),
      analyzeFn: async (p) => {
        attempt += 1;
        events.push(`post:${p.progressId}`);
        if (attempt === 1) {
          return { source: "fallback", status: 502, error: "EMPTY_TRANSCRIPT" };
        }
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
    assert.equal(syncRes.response.source, "api");
    assert.deepEqual(events, [
      "post:prog-attempt-0001",
      "sse:prog-attempt-0001",
      "post:prog-attempt-0002",
      "sse:prog-attempt-0002",
    ]);
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("openAnalyzeProgressStream attaches SSE ticket, avoids reusing consumed ticket on error, and cleans up", async () => {
  const opened = [];
  const requestedTickets = [];
  let ticketSeq = 0;

  class MockEventSource {
    constructor(url) {
      this.url = url;
      this.listeners = new Map();
      this.closeCount = 0;
      opened.push(this);
    }
    addEventListener(name, fn) {
      this.listeners.set(name, fn);
    }
    close() {
      this.closeCount += 1;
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
    {
      EventSourceCtor: MockEventSource,
      hasAccessToken: () => true,
      requestTicket: async (purpose, resourceId) => {
        requestedTickets.push({ purpose, resourceId });
        return `ticket-sse-${++ticketSeq}`;
      },
      initialDelayMs: 0,
      reconnectDelaysMs: [10, 20],
    }
  );

  // Chờ microtask lấy vé SSE lần 1
  await new Promise((r) => setTimeout(r, 15));
  assert.equal(opened.length, 1);
  assert.deepEqual(requestedTickets[0], { purpose: "SSE", resourceId: "prog-sse-0001" });
  assert.match(opened[0].url, /\/analyze-progress\/prog-sse-0001\/stream\?ticket=ticket-sse-1$/);

  // Lỗi mạng thoáng qua (không có .data) -> phải đóng ngay EventSource cũ để tránh lặp vé 1 lần, rồi xin vé mới!
  opened[0].listeners.get("error")({});
  assert.equal(opened[0].closeCount, 1, "Phải đóng EventSource cũ ngay khi lỗi mạng vì vé SSE chỉ dùng 1 lần");

  await new Promise((r) => setTimeout(r, 40));
  assert.equal(opened.length, 2, "Phải mở EventSource mới sau khi xin vé mới");
  assert.match(opened[1].url, /\?ticket=ticket-sse-2$/, "Kết nối lại phải dùng vé SSE mới hoàn toàn");

  opened[1].listeners.get("progress")({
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

  // Malformed JSON event must not throw
  opened[1].listeners.get("progress")({ data: "{broken" });
  assert.equal(received.length, 1);

  // Done event closes EventSource automatically
  opened[1].listeners.get("done")({
    data: JSON.stringify({ status: "done", stage: "done", percent: 100, stageEnd: 100, message: "Xong" }),
  });
  assert.equal(doneCount, 1);
  assert.equal(opened[1].closeCount, 1);

  // Idempotent manual close does not double-close
  close();
  assert.equal(opened[1].closeCount, 1);
});

test("openAnalyzeProgressStream handles rejecting requestTicket and cancels guest initial delay cleanly", async () => {
  const opened = [];
  let calls = 0;

  class MockEventSource {
    constructor(url) {
      this.url = url;
      this.listeners = new Map();
      this.closeCount = 0;
      opened.push(this);
    }
    addEventListener(name, fn) {
      this.listeners.set(name, fn);
    }
    close() {
      this.closeCount += 1;
    }
  }

  // 1. requestTicket reject lần 1 -> không gây unhandledRejection, retry lần 2 thành công
  const closeAuth = openAnalyzeProgressStream(
    "prog-reject-0001",
    { onProgress: () => {} },
    {
      EventSourceCtor: MockEventSource,
      hasAccessToken: () => true,
      requestTicket: async () => {
        calls += 1;
        if (calls === 1) {
          throw new Error("Simulated ticket network error");
        }
        return "recovered-ticket-2";
      },
      reconnectDelaysMs: [15],
    }
  );

  await new Promise((r) => setTimeout(r, 50));
  assert.equal(calls, 2);
  assert.equal(opened.length, 1);
  assert.match(opened[0].url, /\?ticket=recovered-ticket-2$/);
  closeAuth();
  assert.equal(opened[0].closeCount, 1);

  // 2. Guest đóng stream trước khi hết initialDelayMs -> tuyệt đối không mở EventSource
  const closeGuest = openAnalyzeProgressStream(
    "prog-guest-0001",
    { onProgress: () => {} },
    {
      EventSourceCtor: MockEventSource,
      hasAccessToken: () => false,
      initialDelayMs: 40,
      reconnectDelaysMs: [20],
    }
  );
  closeGuest();
  await new Promise((r) => setTimeout(r, 70));
  assert.equal(opened.length, 1, "Không được mở EventSource sau khi đã close() trong lúc chờ initialDelayMs");
});

test("page.tsx wires SSE progress stream via onProgressSession and cleans up in finally + unmount", () => {
  const pageSrc = fs.readFileSync(path.join(FRONTEND_ROOT, "src/app/page.tsx"), "utf-8");
  assert.match(pageSrc, /openAnalyzeProgressStream\(/);
  assert.match(pageSrc, /reportServerProgress\(/);
  assert.match(pageSrc, /createAnalyzeProgressId/);
  assert.match(pageSrc, /mapClipServerProgressToOverall\(/);
  assert.match(pageSrc, /onProgressSession:/);
  assert.match(pageSrc, /activeProgressStreamCloseRef/);
});
