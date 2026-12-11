import type { Sentence, WordInfo } from "@/types";

export type SubtitleFormat = "srt" | "vtt";
export type SubtitleStyle = "default" | "large" | "boxed";

export interface SubtitleExportOptions {
  burnSubtitles: boolean;
  subtitleStyle: SubtitleStyle;
  exportSoftSubtitles: boolean;
}

export const DEFAULT_SUBTITLE_EXPORT_OPTIONS: SubtitleExportOptions = {
  burnSubtitles: false,
  subtitleStyle: "default",
  exportSoftSubtitles: false,
};

export interface SubtitleCue {
  index: number;
  start: number;
  end: number;
  lines: string[];
  fast: boolean;
  approximate: boolean;
}

export interface SubtitleBuildResult {
  cues: SubtitleCue[];
  approximate: boolean;
  fastCueCount: number;
}

interface TimedToken {
  text: string;
  start: number;
  end: number;
  approximate: boolean;
}

const MAX_CHARS_PER_LINE = 42;
const MAX_TOTAL_CHARS = 84;
const MIN_DURATION_SEC = 1.0;
const MAX_DURATION_SEC = 7.0;
const MIN_CUE_EPSILON_SEC = 0.05;
const MAX_CHARS_PER_SEC = 20.0;
const PAUSE_BREAK_SEC = 0.8;
const MIN_GAP_BEFORE_NEXT_SEC = 0.05;

function round3(value: number): number {
  return Math.round(value * 1000) / 1000;
}

function normalizedCharLen(text: string): number {
  if (!text) return 1;
  const base = text
    .replace(/đ/g, "d")
    .replace(/Đ/g, "D")
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "");
  let count = 0;
  for (let i = 0; i < base.length; i++) {
    if (/[a-zA-Z0-9]/.test(base[i])) count++;
  }
  return Math.max(1, count);
}

function interpolateWordTime(
  words: WordInfo[],
  wordCum: number[],
  pos: number,
  isStartBoundary: boolean
): number {
  const n = words.length;
  if (pos <= 0) return words[0].start;
  if (pos >= wordCum[n]) return words[n - 1].end;
  for (let i = 0; i < n; i++) {
    const lo = wordCum[i];
    const hi = wordCum[i + 1];
    if (isStartBoundary && Math.abs(pos - hi) < 1e-9 && i + 1 < n) {
      return words[i + 1].start;
    }
    if (pos >= lo && pos <= hi) {
      const frac = hi > lo ? (pos - lo) / (hi - lo) : 0;
      return words[i].start + (words[i].end - words[i].start) * frac;
    }
  }
  return words[n - 1].end;
}

function tokenizeSentence(sentence: Sentence): TimedToken[] {
  const rawTokens = (sentence.text || "").trim().split(/\s+/).filter(Boolean);
  if (rawTokens.length === 0) return [];

  const validWords: WordInfo[] = (sentence.words || [])
    .filter((w) => Boolean(w && w.word && w.word.trim()))
    .map((w) => ({
      word: w.word.trim(),
      start: Math.max(0, Number(w.start) || 0),
      end: Math.max(Math.max(0, Number(w.start) || 0), Number(w.end) || 0),
    }));

  if (validWords.length > 0) {
    if (rawTokens.length === validWords.length) {
      return rawTokens.map((tok, idx) => ({
        text: tok,
        start: validWords[idx].start,
        end: validWords[idx].end,
        approximate: false,
      }));
    }

    const tokCum = [0];
    for (const tok of rawTokens) {
      tokCum.push(tokCum[tokCum.length - 1] + normalizedCharLen(tok));
    }
    const wordCum = [0];
    for (const w of validWords) {
      wordCum.push(wordCum[wordCum.length - 1] + normalizedCharLen(w.word));
    }
    const totalTok = Math.max(1, tokCum[tokCum.length - 1]);
    const totalWord = Math.max(1, wordCum[wordCum.length - 1]);

    return rawTokens.map((tok, i) => {
      const startPos = (tokCum[i] / totalTok) * totalWord;
      const endPos = (tokCum[i + 1] / totalTok) * totalWord;
      const ts = interpolateWordTime(validWords, wordCum, startPos, true);
      const te = Math.max(ts, interpolateWordTime(validWords, wordCum, endPos, false));
      return { text: tok, start: ts, end: te, approximate: false };
    });
  }

  const sStart = Math.max(0, Number(sentence.start) || 0);
  const sEnd = Math.max(sStart + 0.05, Number(sentence.end) || sStart + 1);
  const totalDur = sEnd - sStart;
  const lens = rawTokens.map((t) => Math.max(1, t.length));
  const totalChars = lens.reduce((acc, n) => acc + n, 0);

  let cursor = sStart;
  return rawTokens.map((tok, idx) => {
    const tokEnd =
      idx === rawTokens.length - 1
        ? sEnd
        : cursor + totalDur * (lens[idx] / totalChars);
    const item: TimedToken = {
      text: tok,
      start: cursor,
      end: Math.max(cursor, tokEnd),
      approximate: true,
    };
    cursor = tokEnd;
    return item;
  });
}

function endsWithSentenceStop(token: string): boolean {
  const trimmed = token.replace(/["'”’)\]}]+$/, "");
  if (!trimmed) return false;
  const last = trimmed[trimmed.length - 1];
  return last === "." || last === "?" || last === "!" || last === "…";
}

/**
 * Chia văn bản cue thành 1 hoặc 2 dòng sao cho cả hai dòng đều <= 42 ký tự (F23 FR-2 #3, AC-1b).
 * Ưu tiên ngắt ngay sau dấu phẩy trong vùng hợp lệ, sau đó tới khoảng trắng gần giữa nhất.
 */
export function splitSubtitleLines(
  rawText: string,
  maxCharsPerLine = MAX_CHARS_PER_LINE
): string[] | null {
  const text = (rawText || "").trim().replace(/\s+/g, " ");
  if (!text) return [];
  if (text.length <= maxCharsPerLine) return [text];

  const mid = text.length / 2;
  let bestComma = -1;
  let bestCommaDist = Number.POSITIVE_INFINITY;
  let bestSpace = -1;
  let bestSpaceDist = Number.POSITIVE_INFINITY;

  for (let i = 1; i < text.length - 1; i++) {
    if (text[i] !== " ") continue;
    const leftLen = i;
    const rightLen = text.length - i - 1;
    if (leftLen > maxCharsPerLine || rightLen > maxCharsPerLine) continue;

    const dist = Math.abs(i - mid);
    if (text[i - 1] === "," && dist < bestCommaDist) {
      bestCommaDist = dist;
      bestComma = i;
    }
    if (dist < bestSpaceDist) {
      bestSpaceDist = dist;
      bestSpace = i;
    }
  }

  const chosen = bestComma >= 0 ? bestComma : bestSpace;
  if (chosen < 0) return null;
  return [text.slice(0, chosen).trim(), text.slice(chosen + 1).trim()];
}

interface DraftCue {
  tokens: TimedToken[];
  start: number;
  end: number;
  approximate: boolean;
  fast: boolean;
}

function draftText(draft: DraftCue): string {
  return draft.tokens.map((t) => t.text).join(" ");
}

function isOverReadingSpeed(draft: DraftCue): boolean {
  const chars = draftText(draft).length;
  const dur = Math.max(0.001, draft.end - draft.start);
  return chars / dur > MAX_CHARS_PER_SEC + 1e-6;
}

function computeMaxEnd(draft: DraftCue, nextStart: number | null): number {
  let ceiling = draft.start + MAX_DURATION_SEC;
  if (nextStart !== null) {
    ceiling = Math.min(ceiling, nextStart - MIN_GAP_BEFORE_NEXT_SEC);
  }
  return Math.max(draft.end, ceiling);
}

function extendDraft(draft: DraftCue, maxAllowedEnd: number): void {
  if (draft.end - draft.start < MIN_DURATION_SEC) {
    draft.end = Math.min(draft.start + MIN_DURATION_SEC, maxAllowedEnd);
  }
  if (isOverReadingSpeed(draft)) {
    const needed = draft.start + draftText(draft).length / MAX_CHARS_PER_SEC;
    draft.end = Math.min(needed, maxAllowedEnd);
  }
}

function splitDraftInHalf(draft: DraftCue): [DraftCue, DraftCue] {
  const totalChars = draftText(draft).length;
  const target = totalChars / 2;
  let bestIdx = 1;
  let bestDist = Number.POSITIVE_INFINITY;
  let acc = 0;

  for (let i = 0; i < draft.tokens.length - 1; i++) {
    if (i > 0) acc += 1;
    acc += draft.tokens[i].text.length;
    const dist = Math.abs(acc - target);
    if (dist < bestDist) {
      bestDist = dist;
      bestIdx = i + 1;
    }
  }

  const leftTokens = draft.tokens.slice(0, bestIdx);
  const rightTokens = draft.tokens.slice(bestIdx);
  const make = (toks: TimedToken[]): DraftCue => ({
    tokens: toks,
    start: toks[0].start,
    end: Math.max(toks[0].start, toks[toks.length - 1].end),
    approximate: toks.some((t) => t.approximate),
    fast: false,
  });
  return [make(leftTokens), make(rightTokens)];
}

/**
 * Xây dựng danh sách cue phụ đề ở phía client (dự phòng tức thì khi video chưa lưu DB).
 */
export function buildCuesFromSentences(sentences: Sentence[]): SubtitleBuildResult {
  if (!sentences || sentences.length === 0) {
    return { cues: [], approximate: false, fastCueCount: 0 };
  }

  let anyApproximate = false;
  const allTokens: TimedToken[] = [];
  for (const s of sentences) {
    if (!s || !s.text || !s.text.trim()) continue;
    const toks = tokenizeSentence(s);
    if (toks.length > 0 && toks[0].approximate) {
      anyApproximate = true;
    }
    allTokens.push(...toks);
  }

  if (allTokens.length === 0) {
    return { cues: [], approximate: anyApproximate, fastCueCount: 0 };
  }

  const drafts: DraftCue[] = [];
  let current: TimedToken[] = [];
  let currentText = "";

  const flush = () => {
    if (current.length === 0) return;
    drafts.push({
      tokens: current,
      start: current[0].start,
      end: Math.max(current[0].start, current[current.length - 1].end),
      approximate: current.some((t) => t.approximate),
      fast: false,
    });
    current = [];
    currentText = "";
  };

  for (const tok of allTokens) {
    if (current.length > 0) {
      const first = current[0];
      const last = current[current.length - 1];
      const pauseGap = tok.start - last.end;
      const candDur = tok.end - first.start;
      const candText = `${currentText} ${tok.text}`;
      const breaksOnLine =
        candText.length > MAX_CHARS_PER_LINE && splitSubtitleLines(candText) === null;

      if (
        pauseGap > PAUSE_BREAK_SEC ||
        candText.length > MAX_TOTAL_CHARS ||
        candDur > MAX_DURATION_SEC ||
        breaksOnLine
      ) {
        flush();
      }
    }

    current.push(tok);
    currentText = currentText ? `${currentText} ${tok.text}` : tok.text;

    const curDur = current[current.length - 1].end - current[0].start;
    if (endsWithSentenceStop(tok.text) && curDur >= MIN_DURATION_SEC) {
      flush();
    }
  }
  flush();

  const adjusted: DraftCue[] = [];
  for (let i = 0; i < drafts.length; i++) {
    const cue = drafts[i];
    const nextStart = i + 1 < drafts.length ? drafts[i + 1].start : null;
    const maxEnd = computeMaxEnd(cue, nextStart);
    extendDraft(cue, maxEnd);

    if (isOverReadingSpeed(cue) && cue.tokens.length >= 2) {
      const [left, right] = splitDraftInHalf(cue);
      extendDraft(left, computeMaxEnd(left, right.start));
      left.fast = isOverReadingSpeed(left);
      extendDraft(right, computeMaxEnd(right, nextStart));
      right.fast = isOverReadingSpeed(right);
      adjusted.push(left, right);
    } else {
      cue.fast = isOverReadingSpeed(cue);
      adjusted.push(cue);
    }
  }

  let fastCueCount = 0;
  const cues: SubtitleCue[] = adjusted.map((draft, idx) => {
    const plain = draftText(draft);
    const lines = splitSubtitleLines(plain) ?? [plain];
    if (draft.fast) fastCueCount++;
    const start = Math.max(0, draft.start);
    const maxDurEnd = start + MAX_DURATION_SEC;
    let end = Math.min(maxDurEnd, Math.max(start + MIN_CUE_EPSILON_SEC, draft.end));
    if (idx + 1 < adjusted.length) {
      const nextStart = Math.max(0, adjusted[idx + 1].start);
      if (end > nextStart) {
        end = Math.max(start, nextStart);
      }
    }
    return {
      index: idx + 1,
      start: round3(start),
      end: round3(end),
      lines,
      fast: draft.fast,
      approximate: draft.approximate,
    };
  });

  return { cues, approximate: anyApproximate, fastCueCount };
}

function formatTimestamp(seconds: number, msSeparator: "," | "."): string {
  const totalMs = Math.max(0, Math.round(seconds * 1000));
  const hours = Math.floor(totalMs / 3_600_000);
  const mins = Math.floor((totalMs % 3_600_000) / 60_000);
  const secs = Math.floor((totalMs % 60_000) / 1_000);
  const ms = totalMs % 1_000;
  const pad2 = (n: number) => String(n).padStart(2, "0");
  const pad3 = (n: number) => String(n).padStart(3, "0");
  return `${pad2(hours)}:${pad2(mins)}:${pad2(secs)}${msSeparator}${pad3(ms)}`;
}

export function formatCuesToSrt(cues: SubtitleCue[]): string {
  if (!cues || cues.length === 0) return "";
  return cues
    .map(
      (cue, idx) =>
        `${idx + 1}\n${formatTimestamp(cue.start, ",")} --> ${formatTimestamp(cue.end, ",")}\n${cue.lines.join("\n")}\n\n`
    )
    .join("");
}

export function formatCuesToVtt(cues: SubtitleCue[]): string {
  if (!cues || cues.length === 0) return "WEBVTT\n\n";
  const body = cues
    .map(
      (cue) =>
        `${formatTimestamp(cue.start, ".")} --> ${formatTimestamp(cue.end, ".")}\n${cue.lines.join("\n")}\n\n`
    )
    .join("");
  return `WEBVTT\n\n${body}`;
}

export function buildSubtitleDownloadFilename(
  videoName: string | undefined,
  format: SubtitleFormat
): string {
  const base = (videoName || "").trim();
  if (!base) return `phu-de.${format}`;
  const cleanName = base.split(/[\\/]/).pop() || base;
  const stem = cleanName.replace(/\.[^/.]+$/, "").trim();
  return `${stem || "phu-de"}.${format}`;
}

export function triggerTextFileDownload(
  content: string,
  fileName: string,
  mimeType: string
): void {
  if (typeof window === "undefined") return;
  const blob = new Blob([content], { type: mimeType });
  const blobUrl = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = blobUrl;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  setTimeout(() => {
    if (document.body.contains(link)) {
      document.body.removeChild(link);
    }
    URL.revokeObjectURL(blobUrl);
  }, 300);
}

export interface SubtitleRenderWarning {
  code: string;
  message: string;
}

/**
 * Gộp danh sách cảnh báo khi cắt song song nhiều phân đoạn: cộng dồn tổng dòng vượt 20 cps
 * vào 1 cảnh báo SUBTITLE_FAST_CUES duy nhất và khử trùng lặp các mã cảnh báo khác.
 */
export function mergeRenderWarnings(
  existing: SubtitleRenderWarning[],
  incoming: SubtitleRenderWarning[]
): SubtitleRenderWarning[] {
  let totalFastCues = 0;
  let hasFastWarning = false;
  const others: SubtitleRenderWarning[] = [];
  const seenOthers = new Set<string>();

  for (const item of [...existing, ...incoming]) {
    if (!item || !item.code) continue;
    if (item.code === "SUBTITLE_FAST_CUES") {
      hasFastWarning = true;
      const m = item.message.match(/(\d+)/);
      totalFastCues += m ? Number.parseInt(m[1], 10) : 1;
      continue;
    }
    const key = `${item.code}::${item.message}`;
    if (!seenOthers.has(key)) {
      seenOthers.add(key);
      others.push(item);
    }
  }

  const merged: SubtitleRenderWarning[] = [];
  if (hasFastWarning) {
    merged.push({
      code: "SUBTITLE_FAST_CUES",
      message: `Có ${totalFastCues} dòng phụ đề vượt 20 ký tự/giây`,
    });
  }
  merged.push(...others);
  return merged;
}

/**
 * Dịch mốc thời gian của một câu transcript (cả `start`/`end` lẫn từng từ trong `words`)
 * khi nối thêm video thứ 2 trở đi vào timeline.
 */
export function shiftSentenceTimestamps(
  sent: Sentence,
  offset: number,
  newId?: string
): Sentence {
  const safeOffset = Number.isFinite(offset) ? offset : 0;
  const shiftWordVal = (v: number) => Number((safeOffset + v).toFixed(3));
  return {
    ...sent,
    id: newId ?? sent.id,
    start: Number((safeOffset + sent.start).toFixed(1)),
    end: Number((safeOffset + sent.end).toFixed(1)),
    words: Array.isArray(sent.words)
      ? sent.words.map((w) => ({
          ...w,
          start: shiftWordVal(w.start),
          end: shiftWordVal(w.end),
        }))
      : sent.words,
  };
}
