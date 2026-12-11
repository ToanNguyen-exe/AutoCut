package com.autocut.subtitle;

import com.autocut.dto.Models.Sentence;
import com.autocut.dto.Models.WordInfo;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Nguồn duy nhất cho thuật toán chia cue phụ đề, cắt theo clip và xuất SRT/VTT (F23 FR-2..FR-4b).
 *
 * <p>Hàm thuần, không phụ thuộc I/O hay Spring context để kiểm thử nhanh và tái sử dụng ở cả
 * {@code SubtitleService}, {@code BatchVideoCutService} và API chia sẻ sau này.
 */
public final class CueBuilder {

    private static final double MIN_CLIPPED_CUE_DURATION = 0.05;

    private CueBuilder() {}

    private record TimedToken(String text, double start, double end, boolean approximate) {}

    private static final class DraftCue {
        final List<TimedToken> tokens;
        double start;
        double end;
        final boolean approximate;
        boolean fast;

        DraftCue(List<TimedToken> tokens, double start, double end, boolean approximate) {
            this.tokens = new ArrayList<>(tokens);
            this.start = start;
            this.end = end;
            this.approximate = approximate;
            this.fast = false;
        }

        String text() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < tokens.size(); i++) {
                if (i > 0) sb.append(' ');
                sb.append(tokens.get(i).text());
            }
            return sb.toString();
        }
    }

    /** Chia cue với bộ quy tắc mặc định của F23 (<= 2 dòng, <= 42 ký tự/dòng, 1-7s, <= 20 cps). */
    public static CueBuildResult build(List<Sentence> sentences) {
        return build(sentences, CueRules.DEFAULT);
    }

    /** Chia cue theo bộ quy tắc tùy chọn. */
    public static CueBuildResult build(List<Sentence> sentences, CueRules rules) {
        CueRules effectiveRules = rules != null ? rules : CueRules.DEFAULT;
        if (sentences == null || sentences.isEmpty()) {
            return new CueBuildResult(List.of(), false, 0);
        }

        boolean anyApproximate = false;
        List<TimedToken> allTokens = new ArrayList<>();
        for (Sentence sentence : sentences) {
            if (sentence == null || sentence.text() == null || sentence.text().isBlank()) {
                continue;
            }
            List<TimedToken> sentenceTokens = tokenizeSentence(sentence);
            if (!sentenceTokens.isEmpty() && sentenceTokens.get(0).approximate()) {
                anyApproximate = true;
            }
            allTokens.addAll(sentenceTokens);
        }

        if (allTokens.isEmpty()) {
            return new CueBuildResult(List.of(), anyApproximate, 0);
        }

        // Bước 1: gom token thành các cue thô tuân thủ ký tự, thời lượng, khoảng lặng và khả năng chia 2 dòng <= 42 ký tự
        List<DraftCue> drafts = groupTokensIntoDrafts(allTokens, effectiveRules);

        // Bước 2: đảm bảo thời lượng tối thiểu (>= 1s) và tốc độ đọc (<= 20 cps): kéo end -> tách đôi -> gắn fast=true
        List<DraftCue> adjusted = enforceDurationAndReadingSpeed(drafts, effectiveRules);

        // Bước 3: chia dòng, chống chồng lấn mốc giữa hai cue liên tiếp và đánh số thứ tự cue
        List<SubtitleCue> cues = new ArrayList<>(adjusted.size());
        int fastCount = 0;
        for (int i = 0; i < adjusted.size(); i++) {
            DraftCue draft = adjusted.get(i);
            String plain = draft.text();
            List<String> lines = splitIntoLines(plain, effectiveRules);
            if (lines == null) {
                lines = List.of(plain);
            }
            if (draft.fast) {
                fastCount++;
            }
            double start = Math.max(0.0, draft.start);
            double maxDurEnd = start + effectiveRules.maxDurationSec();
            double end = Math.min(maxDurEnd, Math.max(start + MIN_CLIPPED_CUE_DURATION, draft.end));
            if (i + 1 < adjusted.size()) {
                double nextStart = Math.max(0.0, adjusted.get(i + 1).start);
                if (end > nextStart) {
                    end = Math.max(start, nextStart);
                }
            }
            cues.add(new SubtitleCue(
                    i + 1,
                    round3(start),
                    round3(end),
                    lines,
                    draft.fast,
                    draft.approximate
            ));
        }

        return new CueBuildResult(cues, anyApproximate, fastCount);
    }

    /**
     * Chia văn bản cue thành 1 hoặc 2 dòng sao cho CẢ HAI DÒNG đều <= {@code maxCharsPerLine} (FR-2 #3, AC-1b).
     * Ưu tiên ngắt ngay sau dấu phẩy (trong các vị trí hợp lệ), sau đó tới khoảng trắng gần giữa nhất.
     * Trả về {@code null} nếu không tồn tại điểm ngắt hợp lệ (ví dụ từ quá dài cần đẩy sang cue sau).
     */
    public static List<String> splitIntoLines(String rawText, CueRules rules) {
        CueRules effectiveRules = rules != null ? rules : CueRules.DEFAULT;
        if (rawText == null) {
            return List.of();
        }
        String text = rawText.trim().replaceAll("\\s+", " ");
        if (text.isEmpty()) {
            return List.of();
        }
        int maxLine = effectiveRules.maxCharsPerLine();
        if (text.length() <= maxLine) {
            return List.of(text);
        }

        double mid = text.length() / 2.0;
        int bestCommaSplit = -1;
        double bestCommaDist = Double.MAX_VALUE;
        int bestSpaceSplit = -1;
        double bestSpaceDist = Double.MAX_VALUE;

        for (int i = 1; i < text.length() - 1; i++) {
            if (text.charAt(i) != ' ') {
                continue;
            }
            int leftLen = i;
            int rightLen = text.length() - i - 1;
            if (leftLen > maxLine || rightLen > maxLine) {
                continue;
            }
            double dist = Math.abs(i - mid);
            if (text.charAt(i - 1) == ',') {
                if (dist < bestCommaDist) {
                    bestCommaDist = dist;
                    bestCommaSplit = i;
                }
            }
            if (dist < bestSpaceDist) {
                bestSpaceDist = dist;
                bestSpaceSplit = i;
            }
        }

        int chosen = (bestCommaSplit >= 0) ? bestCommaSplit : bestSpaceSplit;
        if (chosen < 0) {
            return null;
        }
        return List.of(
                text.substring(0, chosen).trim(),
                text.substring(chosen + 1).trim()
        );
    }

    /**
     * Lọc và dịch mốc phụ đề theo clip `[paddedStart, paddedEnd]` và cộng `introOffsetSec` (FR-4 & FR-4b).
     */
    public static List<SubtitleCue> clipCues(
            List<SubtitleCue> cues,
            double paddedStart,
            double paddedEnd,
            double introOffsetSec
    ) {
        if (cues == null || cues.isEmpty() || paddedEnd <= paddedStart) {
            return List.of();
        }
        double clipLen = paddedEnd - paddedStart;
        double safeIntro = Math.max(0.0, introOffsetSec);
        List<SubtitleCue> clipped = new ArrayList<>();
        int nextIdx = 1;

        for (SubtitleCue cue : cues) {
            if (cue.end() <= paddedStart || cue.start() >= paddedEnd) {
                continue;
            }
            double localStart = Math.max(0.0, cue.start() - paddedStart);
            double localEnd = Math.min(clipLen, cue.end() - paddedStart);
            if (localEnd - localStart < MIN_CLIPPED_CUE_DURATION) {
                continue;
            }
            clipped.add(new SubtitleCue(
                    nextIdx++,
                    round3(localStart + safeIntro),
                    round3(localEnd + safeIntro),
                    cue.lines(),
                    cue.fast(),
                    cue.approximate()
            ));
        }
        return clipped;
    }

    /** Xuất danh sách cue sang định dạng SubRip (.srt, dấu phẩy mili-giây). */
    public static String toSrt(List<SubtitleCue> cues) {
        StringBuilder sb = new StringBuilder();
        if (cues == null || cues.isEmpty()) {
            return "";
        }
        int num = 1;
        for (SubtitleCue cue : cues) {
            sb.append(num++).append('\n');
            sb.append(formatTimestamp(cue.start(), ',')).append(" --> ").append(formatTimestamp(cue.end(), ',')).append('\n');
            sb.append(cue.formattedText()).append("\n\n");
        }
        return sb.toString();
    }

    /** Xuất danh sách cue sang định dạng WebVTT (.vtt, dấu chấm mili-giây). */
    public static String toVtt(List<SubtitleCue> cues) {
        StringBuilder sb = new StringBuilder("WEBVTT\n\n");
        if (cues == null || cues.isEmpty()) {
            return sb.toString();
        }
        for (SubtitleCue cue : cues) {
            sb.append(formatTimestamp(cue.start(), '.')).append(" --> ").append(formatTimestamp(cue.end(), '.')).append('\n');
            sb.append(cue.formattedText()).append("\n\n");
        }
        return sb.toString();
    }

    /** Định dạng giây thành {@code HH:MM:SS,mmm} (SRT) hoặc {@code HH:MM:SS.mmm} (VTT). */
    static String formatTimestamp(double seconds, char msSeparator) {
        long totalMs = Math.max(0L, Math.round(seconds * 1000.0));
        long hours = totalMs / 3_600_000L;
        long mins = (totalMs % 3_600_000L) / 60_000L;
        long secs = (totalMs % 60_000L) / 1_000L;
        long ms = totalMs % 1_000L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d%c%03d", hours, mins, secs, msSeparator, ms);
    }

    // ---------------------------------------------------------------- nội bộ

    private static List<TimedToken> tokenizeSentence(Sentence sentence) {
        String[] rawTokens = sentence.text().trim().split("\\s+");
        if (rawTokens.length == 0) {
            return List.of();
        }

        List<WordInfo> validWords = filterValidWords(sentence.words());
        if (!validWords.isEmpty()) {
            return mapTokensToWords(rawTokens, validWords);
        }

        // FR-3: không có mốc từng từ -> nội suy tuyến tính theo ký tự và đánh dấu approximate=true
        double sStart = Math.max(0.0, sentence.start());
        double sEnd = Math.max(sStart + MIN_CLIPPED_CUE_DURATION, sentence.end());
        double totalDur = sEnd - sStart;
        int[] lens = new int[rawTokens.length];
        int totalChars = 0;
        for (int i = 0; i < rawTokens.length; i++) {
            lens[i] = Math.max(1, rawTokens[i].length());
            totalChars += lens[i];
        }

        List<TimedToken> result = new ArrayList<>(rawTokens.length);
        double cursor = sStart;
        for (int i = 0; i < rawTokens.length; i++) {
            double tokEnd = (i == rawTokens.length - 1)
                    ? sEnd
                    : cursor + totalDur * ((double) lens[i] / totalChars);
            result.add(new TimedToken(rawTokens[i], cursor, Math.max(cursor, tokEnd), true));
            cursor = tokEnd;
        }
        return result;
    }

    private static List<WordInfo> filterValidWords(List<WordInfo> words) {
        if (words == null || words.isEmpty()) {
            return List.of();
        }
        List<WordInfo> valid = new ArrayList<>(words.size());
        for (WordInfo w : words) {
            if (w == null || w.word() == null || w.word().isBlank()) {
                continue;
            }
            double ws = Math.max(0.0, w.start());
            double we = Math.max(ws, w.end());
            valid.add(new WordInfo(w.word().trim(), ws, we));
        }
        return valid;
    }

    private static List<TimedToken> mapTokensToWords(String[] tokens, List<WordInfo> words) {
        List<TimedToken> result = new ArrayList<>(tokens.length);
        // Khớp 1-1 trực tiếp khi số từ không đổi (độ lệch 0.000s)
        if (tokens.length == words.size()) {
            for (int i = 0; i < tokens.length; i++) {
                WordInfo w = words.get(i);
                result.add(new TimedToken(tokens[i], w.start(), Math.max(w.start(), w.end()), false));
            }
            return result;
        }

        // FR-2 #6: nội suy tuyến tính từng khúc theo ranh giới từ dựa trên ký tự đã chuẩn hóa
        int[] tokCum = new int[tokens.length + 1];
        for (int i = 0; i < tokens.length; i++) {
            tokCum[i + 1] = tokCum[i] + normalizedCharLen(tokens[i]);
        }
        int totalTokChars = Math.max(1, tokCum[tokens.length]);

        int[] wordCum = new int[words.size() + 1];
        for (int i = 0; i < words.size(); i++) {
            wordCum[i + 1] = wordCum[i] + normalizedCharLen(words.get(i).word());
        }
        int totalWordChars = Math.max(1, wordCum[words.size()]);

        for (int i = 0; i < tokens.length; i++) {
            double startPos = ((double) tokCum[i] / totalTokChars) * totalWordChars;
            double endPos = ((double) tokCum[i + 1] / totalTokChars) * totalWordChars;
            double ts = interpolateWordTime(words, wordCum, startPos, true);
            double te = interpolateWordTime(words, wordCum, endPos, false);
            if (te < ts) {
                te = ts;
            }
            result.add(new TimedToken(tokens[i], ts, te, false));
        }
        return result;
    }

    private static double interpolateWordTime(List<WordInfo> words, int[] wordCum, double pos, boolean isStartBoundary) {
        int n = words.size();
        if (pos <= 0.0) {
            return words.get(0).start();
        }
        int total = wordCum[n];
        if (pos >= total) {
            return words.get(n - 1).end();
        }
        for (int i = 0; i < n; i++) {
            int lo = wordCum[i];
            int hi = wordCum[i + 1];
            if (isStartBoundary && Math.abs(pos - hi) < 1e-9 && i + 1 < n) {
                return words.get(i + 1).start();
            }
            if (pos >= lo && pos <= hi) {
                WordInfo w = words.get(i);
                double frac = (hi > lo) ? (pos - lo) / (hi - lo) : 0.0;
                return w.start() + (w.end() - w.start()) * frac;
            }
        }
        return words.get(n - 1).end();
    }

    private static int normalizedCharLen(String text) {
        if (text == null || text.isBlank()) {
            return 1;
        }
        String replaced = text.replace('đ', 'd').replace('Đ', 'D');
        String decomposed = Normalizer.normalize(replaced, Normalizer.Form.NFD);
        int count = 0;
        for (int i = 0; i < decomposed.length(); i++) {
            char ch = decomposed.charAt(i);
            if (Character.getType(ch) != Character.NON_SPACING_MARK && Character.isLetterOrDigit(ch)) {
                count++;
            }
        }
        return Math.max(1, count);
    }

    private static List<DraftCue> groupTokensIntoDrafts(List<TimedToken> tokens, CueRules rules) {
        List<DraftCue> drafts = new ArrayList<>();
        List<TimedToken> current = new ArrayList<>();
        StringBuilder currentText = new StringBuilder();

        for (TimedToken tok : tokens) {
            if (!current.isEmpty()) {
                TimedToken first = current.get(0);
                TimedToken last = current.get(current.size() - 1);
                double pauseGap = tok.start() - last.end();
                double candidateDur = tok.end() - first.start();
                String candidateStr = currentText + " " + tok.text();

                boolean breaksOnPause = pauseGap > rules.pauseBreakSec();
                boolean breaksOnChars = candidateStr.length() > rules.maxTotalChars();
                boolean breaksOnDuration = candidateDur > rules.maxDurationSec();
                boolean breaksOnLineSplit = candidateStr.length() > rules.maxCharsPerLine()
                        && splitIntoLines(candidateStr, rules) == null;

                if (breaksOnPause || breaksOnChars || breaksOnDuration || breaksOnLineSplit) {
                    drafts.add(buildDraft(current));
                    current.clear();
                    currentText.setLength(0);
                }
            }

            current.add(tok);
            if (currentText.length() > 0) {
                currentText.append(' ');
            }
            currentText.append(tok.text());

            double curDur = current.get(current.size() - 1).end() - current.get(0).start();
            if (endsWithSentenceStop(tok.text()) && curDur >= rules.minDurationSec()) {
                drafts.add(buildDraft(current));
                current.clear();
                currentText.setLength(0);
            }
        }

        if (!current.isEmpty()) {
            drafts.add(buildDraft(current));
        }
        return drafts;
    }

    private static DraftCue buildDraft(List<TimedToken> tokens) {
        double start = tokens.get(0).start();
        double end = tokens.get(tokens.size() - 1).end();
        boolean approx = tokens.stream().anyMatch(TimedToken::approximate);
        return new DraftCue(tokens, start, Math.max(start, end), approx);
    }

    private static boolean endsWithSentenceStop(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        String trimmed = token.replaceAll("[\"'”’)\\]}]+$", "");
        if (trimmed.isEmpty()) {
            return false;
        }
        char last = trimmed.charAt(trimmed.length() - 1);
        return last == '.' || last == '?' || last == '!' || last == '…';
    }

    private static List<DraftCue> enforceDurationAndReadingSpeed(List<DraftCue> drafts, CueRules rules) {
        List<DraftCue> output = new ArrayList<>(drafts.size());

        for (int i = 0; i < drafts.size(); i++) {
            DraftCue cue = drafts.get(i);
            Double nextStart = (i + 1 < drafts.size()) ? drafts.get(i + 1).start : null;
            double maxEnd = computeMaxAllowedEnd(cue, nextStart, rules);

            extendForMinDurationAndSpeed(cue, maxEnd, rules);

            if (isOverReadingSpeed(cue, rules) && cue.tokens.size() >= 2) {
                List<DraftCue> halves = splitDraftInHalf(cue);
                DraftCue left = halves.get(0);
                DraftCue right = halves.get(1);

                double leftMaxEnd = computeMaxAllowedEnd(left, right.start, rules);
                extendForMinDurationAndSpeed(left, leftMaxEnd, rules);
                left.fast = isOverReadingSpeed(left, rules);

                double rightMaxEnd = computeMaxAllowedEnd(right, nextStart, rules);
                extendForMinDurationAndSpeed(right, rightMaxEnd, rules);
                right.fast = isOverReadingSpeed(right, rules);

                output.add(left);
                output.add(right);
            } else {
                cue.fast = isOverReadingSpeed(cue, rules);
                output.add(cue);
            }
        }
        return output;
    }

    private static double computeMaxAllowedEnd(DraftCue cue, Double nextStart, CueRules rules) {
        double byMaxDur = cue.start + rules.maxDurationSec();
        double ceiling = byMaxDur;
        if (nextStart != null) {
            ceiling = Math.min(ceiling, nextStart - rules.minGapBeforeNextSec());
        }
        // Không bao giờ vượt quá maxDurationSec (kể cả khi một từ đơn bị Whisper gán thời lượng lỗi > 7s)
        if (cue.end > byMaxDur) {
            cue.end = byMaxDur;
        }
        return Math.max(cue.end, ceiling);
    }

    private static void extendForMinDurationAndSpeed(DraftCue cue, double maxAllowedEnd, CueRules rules) {
        double dur = cue.end - cue.start;
        if (dur < rules.minDurationSec()) {
            cue.end = Math.min(cue.start + rules.minDurationSec(), maxAllowedEnd);
        }
        if (isOverReadingSpeed(cue, rules)) {
            int chars = cue.text().length();
            double neededEnd = cue.start + (chars / rules.maxCharsPerSec());
            cue.end = Math.min(neededEnd, maxAllowedEnd);
        }
    }

    private static boolean isOverReadingSpeed(DraftCue cue, CueRules rules) {
        int chars = cue.text().length();
        double dur = Math.max(0.001, cue.end - cue.start);
        return (chars / dur) > (rules.maxCharsPerSec() + 1e-6);
    }

    private static List<DraftCue> splitDraftInHalf(DraftCue cue) {
        int n = cue.tokens.size();
        int totalChars = cue.text().length();
        double halfTarget = totalChars / 2.0;

        int bestIdx = 1;
        double bestDist = Double.MAX_VALUE;
        int acc = 0;
        for (int i = 0; i < n - 1; i++) {
            if (i > 0) acc++;
            acc += cue.tokens.get(i).text().length();
            double dist = Math.abs(acc - halfTarget);
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i + 1;
            }
        }

        List<TimedToken> leftTokens = cue.tokens.subList(0, bestIdx);
        List<TimedToken> rightTokens = cue.tokens.subList(bestIdx, n);
        return List.of(buildDraft(leftTokens), buildDraft(rightTokens));
    }

    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
