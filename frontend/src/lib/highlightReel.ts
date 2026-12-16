import type { Segment, Sentence, TranscriptData } from "@/types";

export interface HighlightSegmentItem {
  segment: Segment;
  score: number;
  rank: number;
  reasons: string[];
  isHighlight: boolean;
  isAutoSelected: boolean;
  isManualPinned: boolean;
  sentences: Sentence[];
}

export interface HighlightRankingResult {
  allItems: HighlightSegmentItem[];
  highlights: HighlightSegmentItem[];
}

export interface HighlightReelEntry {
  item: HighlightSegmentItem;
  duration: number;
  reelStart: number;
  reelEnd: number;
}

export interface HighlightPlaylistTiming {
  entries: HighlightReelEntry[];
  totalHighlightDuration: number;
  originalDuration: number;
  savedPercent: number;
}

export interface HighlightPlaybackAction {
  action: "empty" | "play" | "jump" | "ended";
  targetTime: number;
  segmentId: string | null;
}

const KEY_INSIGHT_KEYWORDS: Array<{ term: string; label: string; boost: number }> = [
  { term: "quan trong", label: "Điểm nhấn quan trọng", boost: 8 },
  { term: "cot loi", label: "Kiến thức cốt lõi", boost: 9 },
  { term: "luu y", label: "Lưu ý dễ sai", boost: 7 },
  { term: "sai lam", label: "Cảnh báo lỗi thường gặp", boost: 8 },
  { term: "tom tat", label: "Tóm tắt trọng tâm", boost: 8 },
  { term: "nguyen tac", label: "Nguyên tắc chính", boost: 7 },
  { term: "vi du", label: "Ví dụ minh họa", boost: 6 },
  { term: "thuc hanh", label: "Thực hành trực tiếp", boost: 6 },
  { term: "ket qua", label: "Kết quả đầu ra", boost: 6 },
  { term: "buoc", label: "Quy trình từng bước", boost: 5 },
  { term: "meo", label: "Mẹo tối ưu", boost: 7 },
  { term: "bi quyet", label: "Kinh nghiệm thực chiến", boost: 7 },
  { term: "chot", label: "Kết luận chính", boost: 7 },
  { term: "tai sao", label: "Giải thích bản chất", boost: 6 },
  { term: "highlight", label: "Từ khóa Highlight", boost: 8 },
  { term: "important", label: "Key Insight", boost: 7 },
  { term: "summary", label: "Summary", boost: 7 },
  { term: "key", label: "Key Point", boost: 6 },
];

function normalizeForMatch(raw: string | undefined | null): string {
  return String(raw || "")
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/đ/g, "d")
    .replace(/Đ/g, "D")
    .toLowerCase()
    .trim();
}

function scoreSectionRole(normalizedSection: string): { delta: number; reason?: string } {
  if (
    normalizedSection.includes("tong ket") ||
    normalizedSection.includes("ket luan") ||
    normalizedSection.includes("summary")
  ) {
    return { delta: 22, reason: "Tổng kết trọng tâm" };
  }
  if (
    normalizedSection.includes("thuc hanh") ||
    normalizedSection.includes("vi du") ||
    normalizedSection.includes("demo")
  ) {
    return { delta: 20, reason: "Thực hành / Ví dụ" };
  }
  if (
    normalizedSection.includes("ly thuyet") ||
    normalizedSection.includes("trong tam")
  ) {
    return { delta: 15, reason: "Nội dung cốt lõi" };
  }
  if (normalizedSection.includes("bai tap") || normalizedSection.includes("hoi dap")) {
    return { delta: 14, reason: "Giải đáp / Bài tập" };
  }
  if (
    normalizedSection.includes("ngoai le") ||
    normalizedSection.includes("chao") ||
    normalizedSection.includes("intro")
  ) {
    return { delta: -12 };
  }
  return { delta: 8 };
}

function collectSegmentSentences(segment: Segment, sentences: Sentence[]): Sentence[] {
  if (!sentences || sentences.length === 0) return [];
  return sentences
    .filter((s) => s.end > segment.start - 0.1 && s.start < segment.end + 0.1)
    .sort((a, b) => a.start - b.start);
}

/**
 * Tự động phân tích, chấm điểm và chọn lọc các phân đoạn nổi bật từ kết quả AI (`segments` + `transcript`),
 * đồng thời áp dụng cờ ghim/bỏ ghim thủ công (`manualOverrides`).
 */
export function rankHighlightSegments(
  segments: Segment[],
  transcript?: TranscriptData,
  manualOverrides?: Record<string, boolean>,
  maxCount?: number
): HighlightRankingResult {
  if (!Array.isArray(segments) || segments.length === 0) {
    return { allItems: [], highlights: [] };
  }

  const orderedByStart = [...segments].sort((a, b) => a.start - b.start);
  const allSentences = transcript?.sentences || [];

  const scored = orderedByStart.map((segment) => {
    const duration = Math.max(0.5, segment.end - segment.start);
    const matchedSentences = collectSegmentSentences(segment, allSentences);
    const combinedText = normalizeForMatch(
      `${segment.topic} ${matchedSentences.map((s) => s.text).join(" ")}`
    );
    const normalizedSection = normalizeForMatch(segment.section);

    let score = 38;
    const reasons: string[] = [];

    const sectionSignal = scoreSectionRole(normalizedSection);
    score += sectionSignal.delta;
    if (sectionSignal.reason) {
      reasons.push(sectionSignal.reason);
    }

    if (duration < 8) {
      score -= 12;
    } else if (duration < 15) {
      score += 4;
    } else if (duration <= 120) {
      score += 18;
      reasons.push("Thời lượng cân đối");
    } else {
      score += 10;
    }

    let keywordBoost = 0;
    for (const kw of KEY_INSIGHT_KEYWORDS) {
      if (combinedText.includes(kw.term)) {
        keywordBoost += kw.boost;
        if (!reasons.includes(kw.label) && reasons.length < 3) {
          reasons.push(kw.label);
        }
        if (keywordBoost >= 28) break;
      }
    }
    score += keywordBoost;

    if (matchedSentences.length > 0) {
      const totalChars = matchedSentences.reduce((sum, s) => sum + s.text.length, 0);
      const charsPerSec = totalChars / duration;
      if (charsPerSec >= 9) {
        score += 9;
        if (reasons.length < 3) reasons.push("Mật độ thông tin cao");
      } else if (charsPerSec >= 5) {
        score += 5;
      }
      if (matchedSentences.some((s) => /\d+|\?/.test(s.text))) {
        score += 4;
      }
    }

    const finalScore = Math.max(5, Math.min(99, Math.round(score)));
    if (reasons.length === 0) {
      reasons.push("Phân đoạn nội dung chính");
    }

    return {
      segment,
      duration,
      score: finalScore,
      reasons: reasons.slice(0, 2),
      sentences: matchedSentences,
    };
  });

  const rankedByScore = [...scored].sort(
    (a, b) => b.score - a.score || b.duration - a.duration || a.segment.start - b.segment.start
  );

  const defaultLimit =
    orderedByStart.length <= 1
      ? 1
      : Math.min(
          orderedByStart.length - 1,
          Math.min(8, Math.max(1, Math.ceil(orderedByStart.length * 0.45)))
        );
  const targetCount = Math.max(1, Math.min(orderedByStart.length, maxCount ?? defaultLimit));

  const rankById = new Map<string, number>();
  rankedByScore.forEach((entry, idx) => {
    rankById.set(entry.segment.id, idx + 1);
  });

  const allItems: HighlightSegmentItem[] = scored.map((entry) => {
    const rank = rankById.get(entry.segment.id) ?? 1;
    const isAutoSelected = rank <= targetCount;
    const override = manualOverrides?.[entry.segment.id];
    const isHighlight = typeof override === "boolean" ? override : isAutoSelected;
    const isManualPinned = override === true && !isAutoSelected;

    return {
      segment: entry.segment,
      score: entry.score,
      rank,
      reasons: isManualPinned ? ["Ghim thủ công", ...entry.reasons].slice(0, 2) : entry.reasons,
      isHighlight,
      isAutoSelected,
      isManualPinned,
      sentences: entry.sentences,
    };
  });

  return {
    allItems,
    highlights: allItems.filter((item) => item.isHighlight),
  };
}

/**
 * Tính toán mốc thời gian nối tiếp của danh sách Highlight (Reel) và tỷ lệ rút gọn thời lượng.
 */
export function computeHighlightPlaylistTiming(
  highlights: HighlightSegmentItem[],
  fullDuration?: number
): HighlightPlaylistTiming {
  if (!highlights || highlights.length === 0) {
    return {
      entries: [],
      totalHighlightDuration: 0,
      originalDuration: Math.max(0, fullDuration || 0),
      savedPercent: 0,
    };
  }

  let cursor = 0;
  const entries: HighlightReelEntry[] = highlights.map((item) => {
    const duration = Math.max(0.1, Number((item.segment.end - item.segment.start).toFixed(2)));
    const reelStart = Number(cursor.toFixed(2));
    const reelEnd = Number((cursor + duration).toFixed(2));
    cursor = reelEnd;
    return { item, duration, reelStart, reelEnd };
  });

  const maxSegEnd = highlights.reduce((max, h) => Math.max(max, h.segment.end), 0);
  const originalDuration = Math.max(maxSegEnd, fullDuration || 0);
  const totalHighlightDuration = Number(cursor.toFixed(2));
  const savedPercent =
    originalDuration > 0
      ? Math.max(0, Math.min(99, Math.round((1 - totalHighlightDuration / originalDuration) * 100)))
      : 0;

  return {
    entries,
    totalHighlightDuration,
    originalDuration,
    savedPercent,
  };
}

/**
 * Đổi mốc thời gian trên thanh tiến độ Highlight Reel sang mốc giây trên video gốc.
 */
export function mapReelTimeToTimelineTime(
  entries: HighlightReelEntry[],
  reelTime: number
): number {
  if (!entries || entries.length === 0) return 0;
  const safeReel = Math.max(0, reelTime);
  for (const entry of entries) {
    if (safeReel <= entry.reelEnd + 0.001) {
      const offset = Math.max(0, Math.min(entry.duration, safeReel - entry.reelStart));
      return Number((entry.item.segment.start + offset).toFixed(2));
    }
  }
  const last = entries[entries.length - 1];
  return Number(last.item.segment.end.toFixed(2));
}

/**
 * Đổi mốc thời gian thực của video sang vị trí tương ứng trên thanh tiến độ Highlight Reel.
 */
export function mapTimelineTimeToReelTime(
  entries: HighlightReelEntry[],
  timelineTime: number
): number {
  if (!entries || entries.length === 0) return 0;
  for (const entry of entries) {
    const seg = entry.item.segment;
    if (timelineTime <= seg.start) {
      return entry.reelStart;
    }
    if (timelineTime <= seg.end + 0.05) {
      const offset = Math.max(0, Math.min(entry.duration, timelineTime - seg.start));
      return Number((entry.reelStart + offset).toFixed(2));
    }
  }
  return entries[entries.length - 1].reelEnd;
}

/**
 * Quyết định hành động phát tiếp theo khi video chạy: tự động nhảy qua các đoạn không thuộc Highlight
 * và kết thúc gọn ở cuối Highlight cuối cùng.
 */
export function findNextHighlightPlaybackAction(
  highlights: HighlightSegmentItem[],
  currentTime: number
): HighlightPlaybackAction {
  if (!highlights || highlights.length === 0) {
    return { action: "empty", targetTime: 0, segmentId: null };
  }

  const sorted = [...highlights].sort((a, b) => a.segment.start - b.segment.start);
  const first = sorted[0];
  const last = sorted[sorted.length - 1];

  if (currentTime < first.segment.start - 0.15) {
    return {
      action: "jump",
      targetTime: first.segment.start,
      segmentId: first.segment.id,
    };
  }

  for (let i = 0; i < sorted.length; i += 1) {
    const curr = sorted[i];
    const next = i + 1 < sorted.length ? sorted[i + 1] : null;
    const hasGapAfter = next ? next.segment.start - curr.segment.end > 0.2 : true;

    const withinStart = currentTime >= curr.segment.start - 0.15;
    const withinEnd = hasGapAfter
      ? currentTime < curr.segment.end - 0.08
      : currentTime < curr.segment.end;

    if (withinStart && withinEnd) {
      return {
        action: "play",
        targetTime: currentTime,
        segmentId: curr.segment.id,
      };
    }

    if (withinStart && !hasGapAfter && next) {
      continue;
    }
  }

  const nextCandidate = sorted.find((h) => h.segment.start > currentTime + 0.05);
  if (nextCandidate && currentTime < last.segment.end - 0.08) {
    return {
      action: "jump",
      targetTime: nextCandidate.segment.start,
      segmentId: nextCandidate.segment.id,
    };
  }

  return {
    action: "ended",
    targetTime: last.segment.end,
    segmentId: last.segment.id,
  };
}

/**
 * Tìm câu thoại phụ đề đồng bộ với mốc thời gian đang phát.
 */
export function findActiveHighlightSentence(
  sentences: Sentence[] | undefined,
  currentTime: number
): Sentence | null {
  if (!sentences || sentences.length === 0) return null;
  const exact = sentences.find(
    (s) => currentTime >= s.start - 0.1 && currentTime <= s.end + 0.1
  );
  return exact || null;
}
