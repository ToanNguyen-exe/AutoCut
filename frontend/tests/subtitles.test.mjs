import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  DEFAULT_SUBTITLE_EXPORT_OPTIONS,
  buildCuesFromSentences,
  buildSubtitleDownloadFilename,
  formatCuesToSrt,
  formatCuesToVtt,
  mergeRenderWarnings,
  shiftSentenceTimestamps,
  splitSubtitleLines,
} from "../src/lib/subtitles.ts";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");

test("splitSubtitleLines keeps both lines <= 42 chars and prefers valid comma (AC-1b)", () => {
  const withValidComma = "Nếu bạn muốn viết mã sạch, hãy chia nhỏ hàm rõ ràng và dễ đọc.";
  const lines1 = splitSubtitleLines(withValidComma);
  assert.ok(lines1 && lines1.length === 2);
  assert.equal(lines1[0], "Nếu bạn muốn viết mã sạch,");
  assert.ok(lines1[0].length <= 42 && lines1[1].length <= 42);

  // AC-1b: dấu phẩy sau ký tự 42 không được dùng để ngắt dòng
  const lateComma = "Chúng ta sẽ phân tích kỹ từng bước thiết kế thuật toán chia, và kiểm thử rất kỹ.";
  assert.ok(lateComma.indexOf(",") > 42);
  const lines2 = splitSubtitleLines(lateComma);
  assert.ok(lines2 && lines2.length === 2);
  assert.ok(lines2[0].length <= 42, `Dòng 1 vượt 42 ký tự: ${lines2[0]}`);
  assert.ok(lines2[1].length <= 42, `Dòng 2 vượt 42 ký tự: ${lines2[1]}`);
  assert.ok(!lines2[0].endsWith(","));
});

test("buildCuesFromSentences breaks on pauses > 0.8s and marks approximate without words", () => {
  const withWords = buildCuesFromSentences([
    {
      id: "S0001",
      start: 0,
      end: 3.8,
      text: "Xin chào bạn Hôm nay học",
      words: [
        { word: "Xin", start: 0.0, end: 0.4 },
        { word: "chào", start: 0.45, end: 0.9 },
        { word: "bạn", start: 0.95, end: 1.3 },
        { word: "Hôm", start: 2.5, end: 2.9 },
        { word: "nay", start: 2.95, end: 3.3 },
        { word: "học", start: 3.35, end: 3.8 },
      ],
    },
  ]);

  assert.equal(withWords.approximate, false);
  assert.equal(withWords.cues.length, 2);
  assert.equal(withWords.cues[0].lines.join(" "), "Xin chào bạn");
  assert.equal(withWords.cues[1].lines.join(" "), "Hôm nay học");

  const withoutWords = buildCuesFromSentences([
    {
      id: "S0001",
      start: 0,
      end: 3.0,
      text: "Transcript cũ không có mốc từng từ.",
    },
  ]);
  assert.equal(withoutWords.approximate, true);
  assert.equal(withoutWords.cues.length, 1);
});

test("formatCuesToSrt and formatCuesToVtt format timestamps correctly with Vietnamese UTF-8", () => {
  const cues = [
    {
      index: 1,
      start: 1.25,
      end: 4.5,
      lines: ["Xin chào tiếng Việt có dấu!", "Dòng hai"],
      fast: false,
      approximate: false,
    },
  ];
  const srt = formatCuesToSrt(cues);
  assert.ok(srt.includes("1\n00:00:01,250 --> 00:00:04,500\nXin chào tiếng Việt có dấu!\nDòng hai\n"));

  const vtt = formatCuesToVtt(cues);
  assert.ok(vtt.startsWith("WEBVTT\n\n"));
  assert.ok(vtt.includes("00:00:01.250 --> 00:00:04.500\nXin chào tiếng Việt có dấu!\nDòng hai\n"));
});

test("buildSubtitleDownloadFilename replaces media extension cleanly", () => {
  assert.equal(buildSubtitleDownloadFilename("Bai05_VongLap.mp4", "srt"), "Bai05_VongLap.srt");
  assert.equal(buildSubtitleDownloadFilename("Bai05_VongLap.mkv", "vtt"), "Bai05_VongLap.vtt");
  assert.equal(buildSubtitleDownloadFilename("", "srt"), "phu-de.srt");
  assert.deepEqual(DEFAULT_SUBTITLE_EXPORT_OPTIONS, {
    burnSubtitles: false,
    subtitleStyle: "default",
    exportSoftSubtitles: false,
  });
});

test("VideoCanvasViewport wires CC toggle, JWT fetch/blob track and URL.revokeObjectURL cleanup", () => {
  const src = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "components", "VideoCanvasViewport.tsx"),
    "utf-8"
  );
  assert.ok(src.includes("<track"), "Phải có thẻ <track> phụ đề trong trình phát video");
  assert.ok(src.includes('kind="subtitles"'), "Thẻ track phải có kind='subtitles'");
  assert.ok(src.includes("fetchVideoSubtitles"), "Phải tải VTT từ backend qua fetchVideoSubtitles (kèm JWT)");
  assert.ok(src.includes("URL.createObjectURL"), "Phải tạo Blob URL cho thẻ <track>");
  assert.ok(src.includes("URL.revokeObjectURL"), "Phải thu hồi Blob URL khi đóng hoặc đổi phụ đề");
});

test("ExportProgressModal and StudioHeader expose burn-in, soft .srt and SRT/VTT download controls", () => {
  const modalSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "components", "ExportProgressModal.tsx"),
    "utf-8"
  );
  assert.ok(modalSrc.includes("burnSubtitles"), "Modal xuất phải có tùy chọn burnSubtitles");
  assert.ok(modalSrc.includes("subtitleStyle"), "Modal xuất phải có lựa chọn subtitleStyle");
  assert.ok(modalSrc.includes("exportSoftSubtitles"), "Modal xuất phải có tùy chọn exportSoftSubtitles");

  const headerSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "components", "StudioHeader.tsx"),
    "utf-8"
  );
  assert.ok(headerSrc.includes("onDownloadSubtitles"), "StudioHeader phải có hành động tải phụ đề .srt/.vtt");
});

test("mergeRenderWarnings aggregates SUBTITLE_FAST_CUES counts cleanly without duplicates (Bug #10)", () => {
  const step1 = mergeRenderWarnings([], [
    { code: "SUBTITLE_FAST_CUES", message: "Có 2 dòng phụ đề vượt 20 ký tự/giây" },
  ]);
  const step2 = mergeRenderWarnings(step1, [
    { code: "SUBTITLE_FAST_CUES", message: "Có 3 dòng phụ đề vượt 20 ký tự/giây" },
  ]);
  const step3 = mergeRenderWarnings(step2, [
    { code: "OTHER_WARN", message: "Cảnh báo khác" },
    { code: "OTHER_WARN", message: "Cảnh báo khác" },
  ]);

  assert.equal(step3.length, 2);
  assert.equal(step3[0].code, "SUBTITLE_FAST_CUES");
  assert.equal(step3[0].message, "Có 5 dòng phụ đề vượt 20 ký tự/giây");
  assert.equal(step3[1].code, "OTHER_WARN");
});

test("Frontend guards merged-mode subtitle options, syncs track onLoad, and resets warnings on close (Bugs #7, #9, #10)", () => {
  const modalSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "components", "ExportProgressModal.tsx"),
    "utf-8"
  );
  assert.ok(
    modalSrc.includes("canApplySubtitles"),
    "Bug #7: ExportProgressModal phải dùng canApplySubtitles để vô hiệu hóa & không gửi phụ đề khi chọn chế độ gộp"
  );

  const viewportSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "components", "VideoCanvasViewport.tsx"),
    "utf-8"
  );
  assert.ok(
    viewportSrc.includes("syncSubtitleTrackMode"),
    "Bug #9: VideoCanvasViewport phải đồng bộ textTracks.mode cả trong loadedmetadata và onLoad của <track>"
  );
  assert.ok(
    viewportSrc.includes("if (!hasSubtitleSource && showSubtitles)"),
    "Bug #9: phải tự tắt showSubtitles khi chuyển sang video không có transcript"
  );

  const pageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "app", "page.tsx"),
    "utf-8"
  );
  assert.ok(
    pageSrc.includes("mergeRenderWarnings"),
    "Bug #10: page.tsx phải gộp cảnh báo SUBTITLE_FAST_CUES thay vì lặp dòng"
  );
});

test("buildCuesFromSentences clamps single corrupt >7s word and prevents overlap with next cue (Audit #6)", () => {
  const longWord = buildCuesFromSentences([
    {
      id: "S0001",
      start: 0,
      end: 12,
      text: "Alo",
      words: [{ word: "Alo", start: 0.0, end: 12.0 }],
    },
  ]);
  assert.equal(longWord.cues.length, 1);
  assert.ok(
    longWord.cues[0].end - longWord.cues[0].start <= 7.001,
    `Cue đơn vượt quá 7s: ${longWord.cues[0].start} -> ${longWord.cues[0].end}`
  );

  const zeroDurOverlap = buildCuesFromSentences([
    {
      id: "S0001",
      start: 1.0,
      end: 1.0,
      text: "Câu đầu tiên rất dài khoảng bảy mươi ký tự để chắc chắn không bị gộp với câu sau",
      words: [
        { word: "Câu", start: 1.0, end: 1.0 },
        { word: "đầu", start: 1.0, end: 1.0 },
        { word: "tiên", start: 1.0, end: 1.0 },
        { word: "rất", start: 1.0, end: 1.0 },
        { word: "dài", start: 1.0, end: 1.0 },
        { word: "khoảng", start: 1.0, end: 1.0 },
        { word: "bảy", start: 1.0, end: 1.0 },
        { word: "mươi", start: 1.0, end: 1.0 },
        { word: "ký", start: 1.0, end: 1.0 },
        { word: "tự", start: 1.0, end: 1.0 },
        { word: "để", start: 1.0, end: 1.0 },
        { word: "chắc", start: 1.0, end: 1.0 },
        { word: "chắn", start: 1.0, end: 1.0 },
        { word: "không", start: 1.0, end: 1.0 },
        { word: "bị", start: 1.0, end: 1.0 },
        { word: "gộp", start: 1.0, end: 1.0 },
        { word: "với", start: 1.0, end: 1.0 },
        { word: "câu", start: 1.0, end: 1.0 },
        { word: "sau", start: 1.0, end: 1.0 },
      ],
    },
    {
      id: "S0002",
      start: 1.02,
      end: 2.5,
      text: "Câu tiếp theo ngay sát phía sau.",
      words: [
        { word: "Câu", start: 1.02, end: 1.3 },
        { word: "tiếp", start: 1.3, end: 1.6 },
        { word: "theo", start: 1.6, end: 1.9 },
        { word: "ngay", start: 1.9, end: 2.1 },
        { word: "sát", start: 2.1, end: 2.3 },
        { word: "phía", start: 2.3, end: 2.4 },
        { word: "sau.", start: 2.4, end: 2.5 },
      ],
    },
  ]);
  assert.ok(zeroDurOverlap.cues.length >= 2);
  for (let i = 0; i + 1 < zeroDurOverlap.cues.length; i++) {
    assert.ok(
      zeroDurOverlap.cues[i].end <= zeroDurOverlap.cues[i + 1].start + 1e-6,
      `Cue ${i + 1} (${zeroDurOverlap.cues[i].end}) không được chồng lấn sang Cue ${i + 2} (${zeroDurOverlap.cues[i + 1].start})`
    );
  }
});

test("Raw video guards, multi-video CC isolation, and StudioHeader a11y/dark-mode (Audit #7 & #8c)", () => {
  const pageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "app", "page.tsx"),
    "utf-8"
  );
  assert.ok(
    pageSrc.includes('data.mode !== "raw"'),
    "Audit #7: không được bật phụ đề sẵn chỉ vì có data.videoId khi video ở trạng thái raw chưa phân tích"
  );

  const viewportSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "components", "VideoCanvasViewport.tsx"),
    "utf-8"
  );
  assert.ok(
    viewportSrc.includes("activeClipIndex === 0"),
    "Audit #7: khi phát clip nối tiếp thứ 2 trở đi không có videoId riêng, không được lấy nhầm phụ đề video đầu tiên"
  );

  const headerSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "components", "StudioHeader.tsx"),
    "utf-8"
  );
  assert.ok(
    headerSrc.includes('aria-haspopup="menu"'),
    "Audit #8c: nút menu Phụ đề phải có aria-haspopup='menu'"
  );
  assert.ok(
    headerSrc.includes("aria-expanded={showSubtitleMenu}"),
    "Audit #8c: nút menu Phụ đề phải có aria-expanded"
  );
  assert.ok(
    headerSrc.includes('event.key === "Escape"'),
    "Audit #8c: menu dropdown phải đóng khi nhấn Escape"
  );
  assert.ok(
    headerSrc.includes("dark:bg-slate-900"),
    "Audit #8c: menu Phụ đề phải hỗ trợ giao diện tối (dark mode)"
  );
});

test("shiftSentenceTimestamps shifts sentence and word timestamps cleanly, and page.tsx wires it + saves transcript (Audit Pass #3 #1 & #3)", () => {
  const shifted = shiftSentenceTimestamps(
    {
      id: "S0001",
      start: 1.2,
      end: 3.4,
      text: "Xin chào",
      words: [
        { word: "Xin", start: 1.2, end: 2.1 },
        { word: "chào", start: 2.2, end: 3.4 },
      ],
    },
    300,
    "S0042"
  );
  assert.equal(shifted.id, "S0042");
  assert.equal(shifted.start, 301.2);
  assert.equal(shifted.end, 303.4);
  assert.deepEqual(shifted.words, [
    { word: "Xin", start: 301.2, end: 302.1 },
    { word: "chào", start: 302.2, end: 303.4 },
  ]);

  const noWords = shiftSentenceTimestamps(
    { id: "S0002", start: 0.5, end: 2.0, text: "Không có words" },
    100
  );
  assert.equal(noWords.start, 100.5);
  assert.equal(noWords.end, 102.0);
  assert.equal(noWords.words, undefined);

  const pageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src", "app", "page.tsx"),
    "utf-8"
  );
  const shiftMatches = pageSrc.match(/shiftSentenceTimestamps\(/g) || [];
  assert.ok(
    shiftMatches.length >= 2,
    `Audit Pass #3 #3: page.tsx phải dùng shiftSentenceTimestamps ở cả 2 nhánh nối video, tìm thấy ${shiftMatches.length}`
  );
  assert.ok(
    pageSrc.includes("transcript: transcript?.sentences?.length ? transcript : undefined"),
    "Audit Pass #3 #1: handleSaveProject phải gửi transcript kèm payload để đồng bộ DB (FR-5)"
  );
});
