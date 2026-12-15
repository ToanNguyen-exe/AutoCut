package com.autocut.service;

import com.autocut.dto.Models.CutPoint;
import com.autocut.dto.Models.CutPointsDTO;
import com.autocut.dto.Models.Segment;
import com.autocut.dto.Models.SegmentsDTO;
import com.autocut.dto.Models.Sentence;
import com.autocut.dto.Models.TranscriptDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phân đoạn AI không được để lại clip dài 1 giây.
 *
 * <p>Lỗi thật gặp trên video 2 giờ: 9 phân đoạn, trong đó có 3 phân đoạn liên tiếp
 * mỗi cái đúng 1,0 giây (S0709→S0709, S0710→S0710, S0711→S0711) vì mỗi phân đoạn chỉ
 * chứa MỘT câu. {@code min_duration: 30} trong config.yaml sinh ra để chặn đúng thứ
 * này, nhưng trước đây không có test nào canh nên lỗi lọt ra bản chạy thật.
 */
class CutPointServiceMinDurationTest {

    private static final double TOTAL = 7191.4;

    /** Dựng transcript 900 câu, mỗi câu ~8 giây, trải hết 7191 giây. */
    private TranscriptDTO transcript(int count) {
        List<Sentence> sentences = new ArrayList<>();
        double step = TOTAL / count;
        for (int i = 0; i < count; i++) {
            String id = String.format("S%04d", i + 1);
            sentences.add(new Sentence(id, i * step, (i + 1) * step,
                    "câu thoại số " + (i + 1) + " nội dung giảng bài", List.of()));
        }
        return new TranscriptDTO("Vibe-Coding-4.mp4", TOTAL, sentences);
    }

    private CutPointsDTO cutPoints() {
        return new CutPointsDTO(List.of());
    }

    private Segment segment(String id, int topicNo, String startId, String endId,
                            double start, double end) {
        return new Segment(id, 1, "Phần 1", topicNo, "Chủ đề " + topicNo, "chu-de-" + topicNo,
                startId, endId, start, end, List.of());
    }

    @Test
    @DisplayName("Phân đoạn 1 giây phải được gộp vào phân đoạn trước, không để lại clip rác")
    void oneSecondSegmentsAreMergedIntoPrevious() {
        CutPointService service = new CutPointService();

        List<Segment> raw = List.of(
                segment("s1", 1, "S0001", "S0103", 0.0, 1087.96),
                segment("s2", 2, "S0104", "S0149", 1087.96, 1457.56),
                // Ba phân đoạn "rác" đúng như dữ liệu thật gặp phải
                segment("s3", 3, "S0709", "S0709", 5798.03, 5799.03),
                segment("s4", 4, "S0710", "S0710", 5799.03, 5800.03),
                segment("s5", 5, "S0711", "S0711", 5800.03, 5801.03),
                segment("s6", 6, "S0712", "S0804", 5801.03, 6753.49)
        );

        SegmentsDTO result = service.snapAndFilterSegments(
                new SegmentsDTO("Vibe-Coding-4.mp4", "BaiGiang", "auto", false, raw),
                transcript(900), cutPoints());

        assertNotNull(result);
        List<Segment> out = result.segments();
        assertNotNull(out);

        for (Segment s : out) {
            double dur = s.end() - s.start();
            assertTrue(dur >= 30.0 - 1e-6,
                    "Phân đoạn '" + s.topic() + "' chỉ " + dur + "s — phải được gộp, tối thiểu 30s");
        }
        assertEquals(3, out.size(),
                "6 phân đoạn vào, 3 cái 1 giây phải gộp lại nên còn 3; thực tế " + out.size());
    }

    @Test
    @DisplayName("Không có phân đoạn nào rỗng hoặc âm thời lượng sau khi xử lý")
    void noEmptyOrNegativeSegments() {
        CutPointService service = new CutPointService();
        List<Segment> raw = List.of(
                segment("s1", 1, "S0001", "S0002", 0.0, 16.0),
                segment("s2", 2, "S0003", "S0003", 16.0, 17.0),
                segment("s3", 3, "S0004", "S0010", 17.0, 88.0)
        );

        SegmentsDTO result = service.snapAndFilterSegments(
                new SegmentsDTO("v.mp4", "L", "auto", false, raw),
                transcript(900), cutPoints());

        for (Segment s : result.segments()) {
            assertTrue(s.end() > s.start(),
                    "Phân đoạn '" + s.topic() + "' có end <= start");
        }
    }
}
