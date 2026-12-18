package com.autocut.subtitle;

import com.autocut.dto.Models.Sentence;
import com.autocut.dto.Models.WordInfo;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử TDD cho F23 — Thuật toán chia cue, dịch mốc theo clip, intro offset và định dạng SRT/VTT.
 */
class SubtitleServiceTest {

    @Test
    void buildCues_respectsMaxDurationAndChars() {
        // AC-1: câu 30 từ dài 12s có mốc từng từ -> mọi cue <= 7s, <= 2 dòng, mỗi dòng <= 42 ký tự, <= 20 cps (trừ fast=true)
        String[] tokens = {
                "Hôm", "nay", "chúng", "ta", "sẽ", "cùng", "nhau", "tìm", "hiểu", "chi",
                "tiết", "về", "vòng", "lặp", "for", "trong", "ngôn", "ngữ", "lập", "trình",
                "Java", "và", "cách", "áp", "dụng", "vào", "bài", "tập", "thực", "tế."
        };
        List<WordInfo> words = new ArrayList<>();
        double t = 0.0;
        for (String tok : tokens) {
            words.add(new WordInfo(tok, round3(t), round3(t + 0.38)));
            t += 0.40;
        }
        Sentence sentence = new Sentence("S0001", 0.0, 12.0, String.join(" ", tokens), words);

        CueBuildResult result = CueBuilder.build(List.of(sentence));
        assertFalse(result.approximate(), "Có word timestamps nên approximate phải là false");
        assertTrue(result.cues().size() >= 2, "Câu 30 từ dài 12s phải được tách thành nhiều cue");

        for (SubtitleCue cue : result.cues()) {
            double dur = cue.end() - cue.start();
            assertTrue(dur <= 7.0 + 1e-6, "Thời lượng cue vượt 7s: " + dur);
            assertTrue(cue.lines().size() >= 1 && cue.lines().size() <= 2,
                    "Số dòng phải từ 1 đến 2: " + cue.lines());
            for (String line : cue.lines()) {
                assertTrue(line.length() <= 42,
                        "Dòng vượt 42 ký tự (" + line.length() + "): " + line);
            }
            assertTrue(cue.plainText().length() <= 84,
                    "Tổng ký tự cue vượt 84: " + cue.plainText().length());
            if (!cue.fast()) {
                double cps = cue.plainText().length() / Math.max(0.001, dur);
                assertTrue(cps <= 20.0 + 0.05, "Tốc độ đọc vượt 20 cps mà không gắn fast=true: " + cps);
            }
        }
    }

    @Test
    void buildCues_breaksOnLongPause() {
        // Khoảng lặng > 0.8s giữa hai từ phải ngắt cue ngay cả khi chưa chạm giới hạn ký tự
        List<WordInfo> words = List.of(
                new WordInfo("Xin", 0.0, 0.4),
                new WordInfo("chào", 0.45, 0.9),
                new WordInfo("bạn", 0.95, 1.3),
                // Pause 1.2s (> 0.8s)
                new WordInfo("Hôm", 2.5, 2.9),
                new WordInfo("nay", 2.95, 3.3),
                new WordInfo("học", 3.35, 3.8)
        );
        Sentence sentence = new Sentence("S0001", 0.0, 3.8, "Xin chào bạn Hôm nay học", words);

        CueBuildResult result = CueBuilder.build(List.of(sentence));
        assertEquals(2, result.cues().size(), "Khoảng lặng > 0.8s phải ngắt thành 2 cue");
        assertEquals("Xin chào bạn", result.cues().get(0).plainText());
        assertEquals("Hôm nay học", result.cues().get(1).plainText());
        assertEquals(2.5, result.cues().get(1).start(), 0.05);
    }

    @Test
    void buildCues_splitsTwoLinesNearMiddlePreferComma() {
        // Cue > 42 ký tự có dấu phẩy ở vùng hợp lệ (cả hai dòng đều <= 42) -> ưu tiên ngắt sau dấu phẩy
        String text = "Nếu bạn muốn viết mã sạch, hãy chia nhỏ hàm rõ ràng và dễ đọc.";
        List<String> lines = CueBuilder.splitIntoLines(text, CueRules.DEFAULT);

        assertNotNull(lines);
        assertEquals(2, lines.size());
        assertEquals("Nếu bạn muốn viết mã sạch,", lines.get(0));
        assertEquals("hãy chia nhỏ hàm rõ ràng và dễ đọc.", lines.get(1));
        assertTrue(lines.get(0).length() <= 42);
        assertTrue(lines.get(1).length() <= 42);
    }

    @Test
    void buildCues_lineSplitNeverExceeds42() {
        // AC-1b: cue 80 ký tự mà dấu phẩy nằm ở ký tự ~60 -> KHÔNG được ngắt ở dấu phẩy (dòng đầu > 42)
        String text = "Chúng ta sẽ phân tích kỹ từng bước thiết kế thuật toán chia, và kiểm thử rất kỹ.";
        assertTrue(text.length() >= 75 && text.length() <= 84);
        int commaIdx = text.indexOf(',');
        assertTrue(commaIdx > 42, "Dấu phẩy phải nằm sau vị trí 42 để kiểm tra AC-1b");

        List<String> lines = CueBuilder.splitIntoLines(text, CueRules.DEFAULT);
        assertNotNull(lines);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).length() <= 42, "Dòng 1 vượt 42 ký tự: " + lines.get(0));
        assertTrue(lines.get(1).length() <= 42, "Dòng 2 vượt 42 ký tự: " + lines.get(1));
        assertFalse(lines.get(0).endsWith(","), "Không được ngắt tại dấu phẩy sau ký tự 42");
    }

    @Test
    void buildCues_readingSpeedOver20_extendsThenSplits() {
        // Trường hợp 1: nói nhanh (50 ký tự trong 1.5s = 33.3 cps) nhưng có khoảng trống sau đó -> kéo end ra để <= 20 cps
        String textExtend = "Đây là một câu ví dụ có năm mươi ký tự rõ ràng nhé.";
        List<WordInfo> extendWords = buildUniformWords(textExtend, 0.0, 1.5);
        Sentence s1 = new Sentence("S0001", 0.0, 1.5, textExtend, extendWords);
        Sentence s2 = new Sentence("S0002", 5.0, 6.5, "Câu kế tiếp sau khoảng nghỉ dài.",
                buildUniformWords("Câu kế tiếp sau khoảng nghỉ dài.", 5.0, 6.5));

        CueBuildResult extendedRes = CueBuilder.build(List.of(s1, s2));
        SubtitleCue firstCue = extendedRes.cues().get(0);
        double extDur = firstCue.end() - firstCue.start();
        assertTrue(extDur >= 2.4, "Cue nhanh phải được kéo end khi có khoảng trống phía sau, actual=" + extDur);
        assertFalse(firstCue.fast(), "Sau khi kéo end tốc độ <= 20 cps nên fast=false");

        // Trường hợp 2: nói cực nhanh liên tiếp không có chỗ kéo -> tách đôi, nửa nào vẫn vượt 20 cps thì gắn fast=true
        String fastText = "Một hai ba bốn năm sáu bảy tám chín mười mười một mười hai mười ba mười bốn.";
        List<WordInfo> fastWords = buildUniformWords(fastText, 0.0, 1.2);
        Sentence sFast = new Sentence("S0001", 0.0, 1.2, fastText, fastWords);
        Sentence sNext = new Sentence("S0002", 1.25, 3.0, "Tiếp nối ngay lập tức.",
                buildUniformWords("Tiếp nối ngay lập tức.", 1.25, 3.0));

        CueBuildResult splitRes = CueBuilder.build(List.of(sFast, sNext));
        assertTrue(splitRes.cues().size() >= 3, "Cue quá nhanh không kéo được phải được tách đôi");
        assertTrue(splitRes.fastCueCount() >= 1, "Cue vẫn vượt 20 cps sau tách phải gắn fast=true");
        assertTrue(splitRes.cues().stream().anyMatch(SubtitleCue::fast));
    }

    @Test
    void buildCues_withoutWords_isApproximate() {
        Sentence s1 = new Sentence("S0001", 0.0, 4.0,
                "Đây là transcript cũ không có mốc từng từ nhưng vẫn cần sinh phụ đề chuẩn.", null);

        CueBuildResult result = CueBuilder.build(List.of(s1));
        assertTrue(result.approximate(), "Thiếu words phải trả approximate=true");
        assertFalse(result.cues().isEmpty());
        assertTrue(result.cues().stream().allMatch(SubtitleCue::approximate));
    }

    @Test
    void clipCues_shiftsByPaddedStartAndClips() {
        // AC-2: clip [100s, 160s], padding 0.3s/0.5s -> [99.7, 160.5]
        List<SubtitleCue> fullCues = List.of(
                new SubtitleCue(1, 50.0, 54.0, List.of("Ngoài vùng trước"), false, false),
                new SubtitleCue(2, 99.0, 102.0, List.of("Giao biên đầu"), false, false),
                new SubtitleCue(3, 120.0, 123.5, List.of("Ở giữa clip"), false, false),
                new SubtitleCue(4, 159.0, 162.0, List.of("Giao biên cuối"), false, false),
                new SubtitleCue(5, 170.0, 174.0, List.of("Ngoài vùng sau"), false, false)
        );

        double paddedStart = 100.0 - 0.3; // 99.7
        double paddedEnd = 160.0 + 0.5;   // 160.5
        List<SubtitleCue> clipped = CueBuilder.clipCues(fullCues, paddedStart, paddedEnd, 0.0);

        assertEquals(3, clipped.size(), "Chỉ giữ đúng 3 cue giao với [99.7, 160.5]");
        assertEquals(1, clipped.get(0).index());
        assertEquals(0.0, clipped.get(0).start(), 1e-3);
        assertEquals(2.3, clipped.get(0).end(), 1e-3);

        assertEquals(2, clipped.get(1).index());
        assertEquals(20.3, clipped.get(1).start(), 1e-3);
        assertEquals(23.8, clipped.get(1).end(), 1e-3);

        assertEquals(3, clipped.get(2).index());
        assertEquals(59.3, clipped.get(2).start(), 1e-3);
        assertEquals(60.8, clipped.get(2).end(), 1e-3);
    }

    @Test
    void clipCues_addsIntroOffset() {
        // FR-4b: intro_offset_sec = 4.0 -> cue đầu bắt đầu >= 00:00:04,000
        List<SubtitleCue> fullCues = List.of(
                new SubtitleCue(1, 10.0, 13.0, List.of("Xin chào các bạn"), false, false),
                new SubtitleCue(2, 14.0, 17.5, List.of("Nội dung chính"), false, false)
        );

        List<SubtitleCue> shifted = CueBuilder.clipCues(fullCues, 10.0, 20.0, 4.0);
        assertEquals(2, shifted.size());
        assertEquals(4.0, shifted.get(0).start(), 1e-3);
        assertEquals(7.0, shifted.get(0).end(), 1e-3);
        assertEquals(8.0, shifted.get(1).start(), 1e-3);
        assertEquals(11.5, shifted.get(1).end(), 1e-3);

        String srt = CueBuilder.toSrt(shifted);
        assertTrue(srt.contains("00:00:04,000 --> 00:00:07,000"), srt);
    }

    @Test
    void toSrt_formatsCommaMilliseconds() {
        List<SubtitleCue> cues = List.of(
                new SubtitleCue(1, 1.25, 4.5, List.of("Xin chào tiếng Việt có dấu!", "Dòng hai"), false, false),
                new SubtitleCue(2, 3661.999, 3665.005, List.of("Hơn một giờ"), false, false)
        );

        String srt = CueBuilder.toSrt(cues);
        assertTrue(srt.contains("1\n00:00:01,250 --> 00:00:04,500\nXin chào tiếng Việt có dấu!\nDòng hai\n"));
        assertTrue(srt.contains("2\n01:01:01,999 --> 01:01:05,005\nHơn một giờ\n"));
        assertFalse(srt.contains("WEBVTT"));
    }

    @Test
    void toVtt_formatsDotMilliseconds() {
        List<SubtitleCue> cues = List.of(
                new SubtitleCue(1, 1.25, 4.5, List.of("Xin chào tiếng Việt!"), false, false),
                new SubtitleCue(2, 62.008, 65.5, List.of("Dòng tiếp theo"), false, false)
        );

        String vtt = CueBuilder.toVtt(cues);
        assertTrue(vtt.startsWith("WEBVTT\n\n"));
        assertTrue(vtt.contains("00:00:01.250 --> 00:00:04.500\nXin chào tiếng Việt!\n"));
        assertTrue(vtt.contains("00:01:02.008 --> 00:01:05.500\nDòng tiếp theo\n"));
    }

    @Test
    void buildCues_zeroDurationGlitchNeverOverlapsNextCue_andClampsCorruptLongWord() {
        // Bug #8a: cue dài 75 ký tự nhưng Whisper gán mốc 1.0..1.0 sát cue sau 1.02..2.5 -> không được chồng lấn next.start
        String longText = "Một hai ba bốn năm sáu bảy tám chín mười mười một mười hai mười ba mười bốn.";
        List<WordInfo> zeroWords = new ArrayList<>();
        for (String tok : longText.split("\\s+")) {
            zeroWords.add(new WordInfo(tok, 1.0, 1.0));
        }
        Sentence sGlitch = new Sentence("S0001", 1.0, 1.0, longText, zeroWords);
        Sentence sNext = new Sentence("S0002", 1.02, 2.5, "Câu kế tiếp rõ ràng.", List.of(
                new WordInfo("Câu", 1.02, 1.4),
                new WordInfo("kế", 1.4, 1.7),
                new WordInfo("tiếp", 1.7, 2.0),
                new WordInfo("rõ", 2.0, 2.2),
                new WordInfo("ràng.", 2.2, 2.5)
        ));

        CueBuildResult res = CueBuilder.build(List.of(sGlitch, sNext));
        assertTrue(res.cues().size() >= 2);
        for (int i = 0; i < res.cues().size() - 1; i++) {
            SubtitleCue cur = res.cues().get(i);
            SubtitleCue next = res.cues().get(i + 1);
            assertTrue(cur.end() <= next.start() + 1e-6,
                    "Cue " + cur.index() + " end=" + cur.end() + " chồng lấn cue sau start=" + next.start());
        }

        // Bug #8b: một từ đơn bị Whisper gán nhầm thời lượng 12 giây -> phải kẹp <= 7.0s (AC-1)
        Sentence sLongWord = new Sentence("S0001", 0.0, 12.0, "SiêuDài", List.of(
                new WordInfo("SiêuDài", 0.0, 12.0)
        ));
        CueBuildResult clamped = CueBuilder.build(List.of(sLongWord));
        assertEquals(1, clamped.cues().size());
        double dur = clamped.cues().get(0).end() - clamped.cues().get(0).start();
        assertTrue(dur <= 7.0 + 1e-6, "Một từ lỗi 12s phải bị kẹp tối đa 7.0s, actual=" + dur);
    }

    private static List<WordInfo> buildUniformWords(String text, double start, double end) {
        String[] parts = text.trim().split("\\s+");
        double step = (end - start) / parts.length;
        List<WordInfo> words = new ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            double ws = start + i * step;
            double we = (i == parts.length - 1) ? end : (start + (i + 1) * step);
            words.add(new WordInfo(parts[i], round3(ws), round3(we)));
        }
        return words;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
