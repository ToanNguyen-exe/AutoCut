package com.autocut.controller;

import com.autocut.repository.VideoRepository;
import com.autocut.service.CacheService;
import com.autocut.service.CloudflareR2Service;
import com.autocut.service.ConfigService;
import com.autocut.video.CutResult;
import com.autocut.video.VideoCutter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * B10 — {@code /render} phải cắt nhiều phân đoạn SONG SONG và chỉ đọc nguồn một lần.
 *
 * <p>Vì sao có test này: giao diện ghi "Đang cắt song song N phân đoạn" nhưng code cũ
 * duyệt {@code for} tuần tự, và mỗi clip lại truyền URL R2 vào ffmpeg nên phải tải
 * lại toàn bộ video nguồn. Đo thật trên video 2 giờ (1,15 GB): một clip 16 phút mất
 * 9 phút, phần lớn là chờ mạng; clip thứ hai phải chờ clip đầu xong mới bắt đầu.
 */
class VideoControllerRenderParallelTest {

    private static final com.autocut.auth.AuthPrincipal PRINCIPAL =
            new com.autocut.auth.AuthPrincipal(1L, "test@autocut.ai", "ADMIN", false, "jti-test");

    private static final String VIDEO_NAME = "test_render_parallel.mp4";

    /** Nguồn phải nằm trong thư mục mà resolveMergeVideoSource quét (uploads/). */
    private Path sourceFile;

    @BeforeEach
    void createSource() throws Exception {
        Files.createDirectories(Path.of("uploads"));
        sourceFile = Path.of("uploads", VIDEO_NAME);
        Files.writeString(sourceFile, "video gia cho test");
    }

    @AfterEach
    void removeSource() throws Exception {
        Files.deleteIfExists(sourceFile);
    }

    /** Mọi lần cắt đều ghi lại thời điểm vào/ra để biết chúng có chồng nhau không. */
    private static final class CutRecorder {
        final AtomicInteger concurrent = new AtomicInteger();
        final AtomicInteger maxConcurrent = new AtomicInteger();
        final List<String> sources = java.util.Collections.synchronizedList(new ArrayList<>());

        void record(String source) {
            sources.add(source);
            int now = concurrent.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(120);   // giả lập ffmpeg đang chạy
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                concurrent.decrementAndGet();
            }
        }
    }

    private VideoCutter cutterThatRecords(CutRecorder recorder) {
        VideoCutter cutter = mock(VideoCutter.class);
        when(cutter.cut(anyString(), anyString(), anyDouble(), anyDouble())).thenAnswer(inv -> {
            String source = inv.getArgument(0);
            String output = inv.getArgument(1);
            recorder.record(source);
            // VideoCutter thật tạo thư mục đích trước khi ghi; mock phải làm y vậy
            // để test không đỏ vì lý do không liên quan.
            Path out = Path.of(output);
            Files.createDirectories(out.getParent());
            Files.writeString(out, "clip");
            return CutResult.success(source, output, 1.0, 2.0, 100, 4);
        });
        return cutter;
    }

    private VideoController controller(VideoCutter cutter) {
        return new VideoController(
                mock(CacheService.class),
                mock(ConfigService.class),
                mock(CloudflareR2Service.class),
                mock(VideoRepository.class),
                cutter);
    }

    /** 4 phân đoạn, mỗi phân đoạn 1 part, cùng một video nguồn. */
    private Map<String, Object> payload() {
        List<Map<String, Object>> segments = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            Map<String, Object> part = new HashMap<>();
            part.put("file", "0" + i + "_phan-doan/clip.mp4");
            part.put("start", i * 10.0);
            part.put("end", i * 10.0 + 5.0);

            Map<String, Object> seg = new HashMap<>();
            seg.put("slug", "clip" + i);
            seg.put("parts", List.of(part));
            segments.add(seg);
        }
        Map<String, Object> body = new HashMap<>();
        body.put("lesson", "BaiGiangParallel");
        body.put("video", VIDEO_NAME);
        body.put("autoConcat", "false");
        body.put("segments", segments);
        return body;
    }

    @Test
    @DisplayName("/render thiếu tên video trả 400 nói rõ thiếu, không nhắc tới tệp demo")
    void renderThieuTenVideoTra400() {
        VideoController controller = controller(cutterThatRecords(new CutRecorder()));
        Map<String, Object> body = payload();
        body.remove("video");

        ResponseEntity<?> res = controller.renderSegments(PRINCIPAL, body, false);

        assertEquals(400, res.getStatusCode().value(), "Thiếu tên video phải là 400: " + res.getBody());
        Map<?, ?> out = (Map<?, ?>) res.getBody();
        assertEquals("MISSING_VIDEO_NAME", out.get("error"));
        String message = String.valueOf(out.get("message"));
        assertTrue(message.contains("video"), "Thông điệp phải nói thiếu tên video: " + message);
        assertTrue(!message.contains("vibe_short"), "Không được nhắc tới tệp demo: " + message);
    }

    @Test
    @DisplayName("/render nhận tên video qua alias fileName (đúng tên /list trả về)")
    void renderNhanAliasFileName() {
        VideoController controller = controller(cutterThatRecords(new CutRecorder()));
        Map<String, Object> body = payload();
        body.remove("video");
        body.put("fileName", VIDEO_NAME);

        ResponseEntity<?> res = controller.renderSegments(PRINCIPAL, body, false);

        assertEquals(200, res.getStatusCode().value(), "Alias fileName phải được nhận: " + res.getBody());
    }

    @Test
    @DisplayName("4 phân đoạn phải được cắt chồng nhau, không tuần tự")
    void renderCutsSegmentsConcurrently() {
        CutRecorder recorder = new CutRecorder();
        VideoController controller = controller(cutterThatRecords(recorder));
        ExecutorService pool = Executors.newFixedThreadPool(3);
        controller.setRenderCutPool(pool);

        long t0 = System.currentTimeMillis();
        ResponseEntity<?> res = controller.renderSegments(PRINCIPAL, payload(), false);
        long elapsed = System.currentTimeMillis() - t0;
        pool.shutdown();

        assertEquals(200, res.getStatusCode().value(), "Render phải thành công: " + res.getBody());

        // Tuần tự: 4 clip × 120ms ≈ 480ms, cao nhất 1 clip cùng lúc.
        // Song song 3 luồng: 2 đợt ≈ 240ms, cao nhất ≥ 2.
        assertTrue(recorder.maxConcurrent.get() >= 2,
                "Phải cắt chồng nhau nhưng cao nhất chỉ có "
                        + recorder.maxConcurrent.get() + " clip cùng lúc");
        assertTrue(elapsed < 460,
                "4 clip × 120ms mà mất " + elapsed + " ms — vẫn đang cắt tuần tự");
    }

    @Test
    @DisplayName("Nguồn video chỉ được đọc một lần cho tất cả phân đoạn")
    void renderReadsSourceOnce() {
        CutRecorder recorder = new CutRecorder();
        VideoController controller = controller(cutterThatRecords(recorder));

        controller.renderSegments(PRINCIPAL, payload(), false);

        long distinct = recorder.sources.stream().distinct().count();
        assertEquals(1, distinct,
                "Mọi clip phải cắt từ cùng một nguồn, nhưng thấy " + distinct + " nguồn khác nhau");
        assertEquals(4, recorder.sources.size(), "Phải cắt đủ 4 clip");
    }

    @Test
    @DisplayName("Kết quả trả về giữ đúng thứ tự phân đoạn dù clip nào xong trước")
    @SuppressWarnings("unchecked")
    void renderKeepsSegmentOrder() {
        CutRecorder recorder = new CutRecorder();
        VideoController controller = controller(cutterThatRecords(recorder));
        ExecutorService pool = Executors.newFixedThreadPool(3);
        controller.setRenderCutPool(pool);

        ResponseEntity<?> res = controller.renderSegments(PRINCIPAL, payload(), false);
        pool.shutdown();
        assertNotNull(res.getBody());

        Map<String, Object> body = (Map<String, Object>) res.getBody();
        List<Map<String, Object>> files = (List<Map<String, Object>>) body.get("renderedFiles");
        assertNotNull(files, "Response phải có renderedFiles: " + body);
        assertEquals(4, files.size());

        for (int i = 0; i < files.size(); i++) {
            String expectedPrefix = "0" + (i + 1) + "_phan-doan/";
            String actual = String.valueOf(files.get(i).get("file"));
            assertTrue(actual.startsWith(expectedPrefix),
                    "Phân đoạn thứ " + (i + 1) + " phải là " + expectedPrefix + " nhưng là " + actual);
        }
    }

    @Test
    @DisplayName("Không có pool (test dựng tay) thì vẫn cắt tuần tự và thành công")
    void renderFallsBackToSequentialWithoutPool() {
        CutRecorder recorder = new CutRecorder();
        VideoController controller = controller(cutterThatRecords(recorder));
        // Cố ý KHÔNG gọi setRenderCutPool — mô phỏng đúng hành vi cũ.

        ResponseEntity<?> res = controller.renderSegments(PRINCIPAL, payload(), false);

        assertEquals(200, res.getStatusCode().value(), "Body: " + res.getBody());
        assertEquals(1, recorder.maxConcurrent.get(), "Không có pool thì phải chạy tuần tự");
        assertEquals(4, recorder.sources.size());
    }
}
