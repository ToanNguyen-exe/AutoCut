import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");

test("rankHighlightSegments chon loc cac doan noi bat tu AI segments + transcript va ho tro ghim/bo ghim thu cong", async () => {
  const mod = await import("../src/lib/highlightReel.ts");
  assert.equal(typeof mod.rankHighlightSegments, "function", "Phải export rankHighlightSegments");

  const segments = [
    {
      id: "seg_1",
      section_no: 1,
      section: "Ngoài lề",
      topic_no: 1,
      topic: "Chào đầu giờ kiểm tra mic",
      slug: "chao-dau-gio",
      start_id: "S0001",
      end_id: "S0001",
      start: 0,
      end: 6,
      parts: [],
    },
    {
      id: "seg_2",
      section_no: 2,
      section: "Lý thuyết",
      topic_no: 2,
      topic: "Nguyên tắc cốt lõi cần nhớ khi cắt video",
      slug: "nguyen-tac-cot-loi",
      start_id: "S0002",
      end_id: "S0003",
      start: 6,
      end: 36,
      parts: [],
    },
    {
      id: "seg_3",
      section_no: 3,
      section: "Thực hành ví dụ",
      topic_no: 3,
      topic: "Ví dụ thực tế sửa lỗi quan trọng",
      slug: "vi-du-thuc-te",
      start_id: "S0004",
      end_id: "S0005",
      start: 36,
      end: 72,
      parts: [],
    },
    {
      id: "seg_4",
      section_no: 4,
      section: "Tổng kết",
      topic_no: 4,
      topic: "Tóm tắt 3 bước chốt lại buổi học",
      slug: "tom-tat-3-buoc",
      start_id: "S0006",
      end_id: "S0007",
      start: 72,
      end: 96,
      parts: [],
    },
  ];

  const transcript = {
    video: "demo.mp4",
    duration: 96,
    sentences: [
      { id: "S0001", start: 0, end: 5, text: "Alo alo mọi người nghe rõ không ạ?" },
      { id: "S0002", start: 6, end: 20, text: "Điểm quan trọng và cốt lõi nhất là phải kiểm tra biên câu." },
      { id: "S0003", start: 20, end: 36, text: "Lưu ý nguyên tắc này để tránh sai lầm khi render." },
      { id: "S0004", start: 36, end: 54, text: "Bây giờ là ví dụ minh họa từng bước xử lý thực tế." },
      { id: "S0005", start: 54, end: 72, text: "Kết quả cho thấy tốc độ nhanh hơn gấp đôi." },
      { id: "S0006", start: 72, end: 84, text: "Tóm tắt lại 3 bước chính chúng ta vừa thực hành." },
      { id: "S0007", start: 84, end: 96, text: "Mọi người nhớ lưu ý các điểm này nhé." },
    ],
  };

  const autoResult = mod.rankHighlightSegments(segments, transcript);
  assert.equal(autoResult.allItems.length, 4);
  assert.ok(autoResult.highlights.length >= 2 && autoResult.highlights.length < 4);

  // Phần ngoài lề ngắn không nên vượt điểm nội dung cốt lõi/tổng kết
  const introItem = autoResult.allItems.find((item) => item.segment.id === "seg_1");
  const coreItem = autoResult.allItems.find((item) => item.segment.id === "seg_2");
  assert.ok(coreItem.score > introItem.score);
  assert.equal(introItem.isHighlight, false);

  // Playlist highlight phải giữ đúng thứ tự thời gian tăng dần
  for (let i = 1; i < autoResult.highlights.length; i++) {
    assert.ok(autoResult.highlights[i].segment.start >= autoResult.highlights[i - 1].segment.start);
  }

  // Override thủ công: ghim seg_1, bỏ ghim seg_2
  const manualResult = mod.rankHighlightSegments(segments, transcript, {
    seg_1: true,
    seg_2: false,
  });
  const manualIds = manualResult.highlights.map((h) => h.segment.id);
  assert.ok(manualIds.includes("seg_1"), "Ghim thủ công phải ép seg_1 vào playlist");
  assert.ok(!manualIds.includes("seg_2"), "Bỏ ghim thủ công phải loại seg_2 khỏi playlist");
});

test("computeHighlightPlaylistTiming, mapReelTimeToTimelineTime va findNextHighlightPlaybackAction phat noi tiep chinh xac", async () => {
  const mod = await import("../src/lib/highlightReel.ts");

  const highlights = [
    {
      segment: { id: "h1", start: 10, end: 25, topic: "Đoạn 1", section: "Lý thuyết" },
      score: 90,
      rank: 1,
      reasons: ["Nội dung trọng tâm"],
      isHighlight: true,
      isAutoSelected: true,
      isManualPinned: false,
      sentences: [],
    },
    {
      segment: { id: "h2", start: 60, end: 80, topic: "Đoạn 2", section: "Tổng kết" },
      score: 85,
      rank: 2,
      reasons: ["Tổng kết"],
      isHighlight: true,
      isAutoSelected: true,
      isManualPinned: false,
      sentences: [],
    },
  ];

  const timing = mod.computeHighlightPlaylistTiming(highlights, 100);
  assert.equal(timing.totalHighlightDuration, 35);
  assert.equal(timing.savedPercent, 65);
  assert.equal(timing.entries.length, 2);
  assert.deepEqual(
    { start: timing.entries[0].reelStart, end: timing.entries[0].reelEnd },
    { start: 0, end: 15 }
  );
  assert.deepEqual(
    { start: timing.entries[1].reelStart, end: timing.entries[1].reelEnd },
    { start: 15, end: 35 }
  );

  // Tua trong reel ở giây 20 -> nằm ở giây 65 trên timeline gốc (5s trong h2)
  assert.equal(mod.mapReelTimeToTimelineTime(timing.entries, 20), 65);
  assert.equal(mod.mapTimelineTimeToReelTime(timing.entries, 65), 20);

  // Tự động nhảy qua đoạn đầu không phải highlight
  const jumpStart = mod.findNextHighlightPlaybackAction(highlights, 2);
  assert.equal(jumpStart.action, "jump");
  assert.equal(jumpStart.targetTime, 10);
  assert.equal(jumpStart.segmentId, "h1");

  // Đang phát bên trong h1
  const playing = mod.findNextHighlightPlaybackAction(highlights, 18);
  assert.equal(playing.action, "play");
  assert.equal(playing.segmentId, "h1");

  // Chạm cuối h1 -> nhảy thẳng tới đầu h2 (bỏ qua 25..60)
  const skipGap = mod.findNextHighlightPlaybackAction(highlights, 25);
  assert.equal(skipGap.action, "jump");
  assert.equal(skipGap.targetTime, 60);
  assert.equal(skipGap.segmentId, "h2");

  // Chạm cuối h2 -> kết thúc playlist
  const ended = mod.findNextHighlightPlaybackAction(highlights, 80);
  assert.equal(ended.action, "ended");
  assert.equal(ended.targetTime, 80);
  assert.equal(ended.segmentId, "h2");
});

test("findActiveHighlightSentence dong bo dung cau thoai phu de theo moc thoi gian", async () => {
  const mod = await import("../src/lib/highlightReel.ts");
  const sentences = [
    { id: "S0001", start: 10, end: 15, text: "Câu đầu tiên." },
    { id: "S0002", start: 15.2, end: 22, text: "Câu thứ hai." },
  ];

  const active = mod.findActiveHighlightSentence(sentences, 16.5);
  assert.equal(active?.id, "S0002");
  assert.equal(mod.findActiveHighlightSentence(sentences, 3.0), null);
});

test("StudioSidebar, HighlightPlayerView va page.tsx tich hop tab Highlight va banner sau khi AI phan tich", () => {
  const sidebarSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/StudioSidebar.tsx"),
    "utf-8"
  );
  const pageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/app/page.tsx"),
    "utf-8"
  );
  const highlightPath = path.join(FRONTEND_ROOT, "src/components/HighlightPlayerView.tsx");

  assert.ok(fs.existsSync(highlightPath), "Phải tồn tại HighlightPlayerView.tsx");
  const highlightSrc = fs.readFileSync(highlightPath, "utf-8");

  assert.ok(sidebarSrc.includes('"highlight"'), "StudioSidebar phải hỗ trợ tab highlight");
  assert.ok(highlightSrc.includes("rankHighlightSegments"), "HighlightPlayerView phải dùng rankHighlightSegments");
  assert.ok(highlightSrc.includes("findNextHighlightPlaybackAction"), "HighlightPlayerView phải tự nhảy đoạn highlight nối tiếp");
  assert.ok(highlightSrc.includes("findActiveHighlightSentence"), "HighlightPlayerView phải hiển thị phụ đề đồng bộ");
  assert.ok(pageSrc.includes("HighlightPlayerView"), "page.tsx phải render HighlightPlayerView khi mở tab highlight");
  assert.ok(pageSrc.includes("Phát Highlight ngay"), "page.tsx phải hiển thị nút Phát Highlight ngay khi AI phân tích xong");
});
