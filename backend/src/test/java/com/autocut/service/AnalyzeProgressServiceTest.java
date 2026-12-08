package com.autocut.service;

import com.autocut.controller.VideoController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AnalyzeProgressServiceTest {

    @TempDir
    Path tempRoot;

    private AnalyzeProgressService service;

    @BeforeEach
    void setUp() {
        service = new AnalyzeProgressService();
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    @Test
    void validatesProgressIdAndBlocksPathTraversal() {
        assertTrue(service.isValidProgressId("550e8400-e29b-41d4-a716-446655440000"));
        assertTrue(service.isValidProgressId("job12345"));

        assertFalse(service.isValidProgressId(null));
        assertFalse(service.isValidProgressId(""));
        assertFalse(service.isValidProgressId("short"));
        assertFalse(service.isValidProgressId("../secrets"));
        assertFalse(service.isValidProgressId("..\\windows"));
        assertFalse(service.isValidProgressId("abc/def12345"));
        assertFalse(service.isValidProgressId("abc def 12345"));

        assertThrows(IllegalArgumentException.class,
                () -> service.resolveProgressFile(tempRoot, "../../etc/passwd"));

        Path resolved = service.resolveProgressFile(tempRoot, "550e8400-e29b-41d4-a716-446655440000");
        assertTrue(resolved.startsWith(tempRoot.resolve("cache").resolve("progress").toAbsolutePath().normalize()));
        assertTrue(resolved.getFileName().toString().endsWith(".json"));
    }

    @Test
    void preparesReadsAndResilientlyHandlesTransientMalformedJson() throws Exception {
        String id = "progress-test-0001";
        Path file = service.prepareProgressFile(tempRoot, id);
        assertTrue(Files.exists(file));

        AnalyzeProgressService.ProgressSnapshot initial = service.readSnapshot(file, null);
        assertEquals("running", initial.status());
        assertEquals("probe", initial.stage());

        // Mô phỏng Python ghi snapshot mới ra file
        Files.writeString(
                file,
                "{\"status\":\"running\",\"stage\":\"whisper\",\"percent\":42.5,\"stageEnd\":70,\"message\":\"Đang bóc băng 12:00 / 28:00\",\"updatedAt\":1765000001.5}",
                StandardCharsets.UTF_8
        );
        AnalyzeProgressService.ProgressSnapshot updated = service.readSnapshot(file, initial);
        assertEquals("whisper", updated.stage());
        assertEquals(42.5, updated.percent(), 0.01);
        assertEquals(70.0, updated.stageEnd(), 0.01);
        assertTrue(updated.message().contains("12:00 / 28:00"));

        // Mô phỏng file bị ghi dở / lỗi JSON tạm thời -> trả về fallback gần nhất, không crash
        Files.writeString(file, "{\"status\":\"running\",\"perc", StandardCharsets.UTF_8);
        AnalyzeProgressService.ProgressSnapshot recovered = service.readSnapshot(file, updated);
        assertEquals(42.5, recovered.percent(), 0.01);
        assertEquals("whisper", recovered.stage());
    }

    @Test
    void markTerminalSetsDone100OrErrorWithoutJumpingTo100() throws Exception {
        Path okFile = service.prepareProgressFile(tempRoot, "progress-ok-0001");
        service.markTerminal(okFile, true, "Hoàn tất 4 đoạn");
        AnalyzeProgressService.ProgressSnapshot okSnap = service.readSnapshot(okFile, null);
        assertEquals("done", okSnap.status());
        assertEquals("done", okSnap.stage());
        assertEquals(100.0, okSnap.percent(), 0.01);

        Path errFile = service.prepareProgressFile(tempRoot, "progress-err-0001");
        Files.writeString(
                errFile,
                "{\"status\":\"running\",\"stage\":\"whisper\",\"percent\":38.0,\"stageEnd\":70,\"message\":\"Bóc băng\",\"updatedAt\":100}",
                StandardCharsets.UTF_8
        );
        service.markTerminal(errFile, false, "Mất kết nối Whisper");
        AnalyzeProgressService.ProgressSnapshot errSnap = service.readSnapshot(errFile, null);
        assertEquals("error", errSnap.status());
        assertEquals(38.0, errSnap.percent(), 0.01);
        assertTrue(errSnap.message().contains("Mất kết nối Whisper"));
    }

    @Test
    void purgesStaleFilesOlderThanTtlWhileKeepingFreshOnes() throws Exception {
        Path stale = service.prepareProgressFile(tempRoot, "progress-stale-01");
        Path fresh = service.prepareProgressFile(tempRoot, "progress-fresh-01");
        Files.setLastModifiedTime(stale, FileTime.from(Instant.now().minusSeconds(7200)));

        service.purgeStaleFiles(tempRoot.resolve("cache").resolve("progress"), 3600_000L);

        assertFalse(Files.exists(stale), "File cũ hơn 1 giờ phải bị dọn");
        assertTrue(Files.exists(fresh), "File mới tạo phải được giữ lại");
    }

    @Test
    void sseEmitterStopsPollingTaskCleanlyWhenFileTransitionsToDoneOrError() throws Exception {
        Path file = service.prepareProgressFile(tempRoot, "progress-sse-0001");
        SseEmitter emitter = service.openStream(file, 30L, 5000L);
        assertNotNull(emitter);
        assertEquals(1, service.getActiveStreamCount());

        Files.writeString(
                file,
                "{\"status\":\"running\",\"stage\":\"whisper\",\"percent\":55.0,\"stageEnd\":70,\"message\":\"Bóc băng\",\"updatedAt\":200}",
                StandardCharsets.UTF_8
        );
        Thread.sleep(80);
        assertEquals(1, service.getActiveStreamCount(), "Khi đang chạy thì stream vẫn phải hoạt động");

        service.markTerminal(file, true, "Xong!");
        long deadline = System.currentTimeMillis() + 2000;
        while (service.getActiveStreamCount() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        assertEquals(0, service.getActiveStreamCount(), "Stream task phải tự dừng ngay khi file ghi status=done");
    }

    @Test
    void controllerEndpointStreamsRealSseAndRejectsInvalidId() throws Exception {
        VideoController controller = new VideoController(
                new CacheService(),
                new ConfigService(),
                null,
                null
        );
        controller.setAnalyzeProgressService(service);

        MockHttpServletResponse badResp = new MockHttpServletResponse();
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> controller.streamAnalyzeProgress("../bad", badResp)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());

        // Tạo file đã hoàn tất trong cache/progress thật tạm thời để kiểm chứng nguyên luồng MockMvc SSE
        String validId = "test-sse-mvc-00001";
        Path root = Path.of("").toAbsolutePath();
        if (root.getFileName() != null && "backend".equalsIgnoreCase(root.getFileName().toString())) {
            root = root.getParent();
        }
        Path progressFile = service.prepareProgressFile(root, validId);
        try {
            service.markTerminal(progressFile, true, "Hoàn tất SSE MockMvc");
            MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

            MvcResult mvcResult = mockMvc.perform(get("/api/video/analyze-progress/" + validId + "/stream"))
                    .andExpect(request().asyncStarted())
                    .andReturn();

            mockMvc.perform(asyncDispatch(mvcResult))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Accel-Buffering", "no"))
                    .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")));

            String body = mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertTrue(body.contains("event:progress"), "Phải có event:progress trong luồng SSE, nhận: " + body);
            assertTrue(body.contains("event:done"), "Phải có event:done trong luồng SSE, nhận: " + body);
            assertTrue(body.contains("Hoàn tất SSE MockMvc"));
            assertEquals(0, service.getActiveStreamCount());
        } finally {
            Files.deleteIfExists(progressFile);
        }
    }
}
