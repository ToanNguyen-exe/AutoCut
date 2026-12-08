package com.autocut.service;

import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.TicketAuthFilter;
import com.autocut.auth.TicketService;
import com.autocut.controller.AnalyzeProgressController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AnalyzeProgressServiceTest {

    @TempDir
    Path tempRoot;

    private AnalyzeProgressService service;

    private static final AuthPrincipal OWNER = new AuthPrincipal(101L, "owner@autocut.vn", "INSTRUCTOR", false, "jti-1");
    private static final AuthPrincipal STRANGER = new AuthPrincipal(202L, "stranger@autocut.vn", "INSTRUCTOR", false, "jti-2");
    private static final AuthPrincipal ADMIN = new AuthPrincipal(1L, "admin@autocut.vn", "ADMIN", false, "jti-0");

    @BeforeEach
    void setUp() {
        service = new AnalyzeProgressService(
                AnalyzeProgressService.DEFAULT_MAX_GLOBAL_STREAMS,
                AnalyzeProgressService.DEFAULT_MAX_STREAMS_PER_OWNER,
                0L
        );
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        service.onShutdown();
        SecurityContextHolder.clearContext();
    }

    @Test
    void compliesWithAd10UsesSpringScheduledWithoutOwnExecutorService() throws Exception {
        for (Field field : AnalyzeProgressService.class.getDeclaredFields()) {
            assertFalse(
                    ExecutorService.class.isAssignableFrom(field.getType()),
                    "AD-10 cấm tự tạo ExecutorService/ScheduledExecutorService: " + field.getName()
            );
        }
        Method pollMethod = AnalyzeProgressService.class.getMethod("pollActiveStreams");
        Method cleanupMethod = AnalyzeProgressService.class.getMethod("cleanupExpiredSessions");
        assertNotNull(pollMethod.getAnnotation(Scheduled.class), "pollActiveStreams phải gắn @Scheduled");
        assertNotNull(cleanupMethod.getAnnotation(Scheduled.class), "cleanupExpiredSessions phải gắn @Scheduled");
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
    void preparesReadsResilientlyAndPreventsCrossUserOverwriteHijack() throws Exception {
        String id = "progress-test-0001";
        Path file = service.registerSession(tempRoot, id, OWNER);
        assertNotNull(file);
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

        // Người lạ cố đăng ký trùng progressId đang chạy -> bị chặn và KHÔNG được ghi đè file của chủ
        Path hijacked = service.registerSession(tempRoot, id, STRANGER);
        assertNull(hijacked, "Không được phép ghi đè progressId thuộc chủ sở hữu khác");
        AnalyzeProgressService.ProgressSnapshot stillIntact = service.readSnapshot(file, null);
        assertEquals(42.5, stillIntact.percent(), 0.01);

        // Mô phỏng file bị ghi dở / lỗi JSON tạm thời -> trả về fallback gần nhất, không crash
        Files.writeString(file, "{\"status\":\"running\",\"perc", StandardCharsets.UTF_8);
        AnalyzeProgressService.ProgressSnapshot recovered = service.readSnapshot(file, updated);
        assertEquals(42.5, recovered.percent(), 0.01);
        assertEquals("whisper", recovered.stage());
    }

    @Test
    void markTerminalSetsDone100OrErrorWithoutJumpingTo100AndCleanupRemovesFiles() throws Exception {
        String okId = "progress-ok-0001";
        Path okFile = service.registerSession(tempRoot, okId, OWNER);
        service.markTerminal(okId, okFile, true, "Hoàn tất 4 đoạn");
        AnalyzeProgressService.ProgressSnapshot okSnap = service.readSnapshot(okFile, null);
        assertEquals("done", okSnap.status());
        assertEquals("done", okSnap.stage());
        assertEquals(100.0, okSnap.percent(), 0.01);

        String errId = "progress-err-0001";
        Path errFile = service.registerSession(tempRoot, errId, OWNER);
        Files.writeString(
                errFile,
                "{\"status\":\"running\",\"stage\":\"whisper\",\"percent\":38.0,\"stageEnd\":70,\"message\":\"Bóc băng\",\"updatedAt\":100}",
                StandardCharsets.UTF_8
        );
        service.markTerminal(errId, errFile, false, "Mất kết nối Whisper");
        AnalyzeProgressService.ProgressSnapshot errSnap = service.readSnapshot(errFile, null);
        assertEquals("error", errSnap.status());
        assertEquals(38.0, errSnap.percent(), 0.01);
        assertTrue(errSnap.message().contains("Mất kết nối Whisper"));

        service.scheduleCleanup(okId);
        service.cleanupExpiredSessions();
        assertFalse(Files.exists(okFile), "cleanupExpiredSessions phải xóa tệp đã tới hạn dọn");
        assertTrue(Files.exists(errFile), "Phiên chưa scheduleCleanup vẫn được giữ");
    }

    @Test
    void purgesStaleFilesOlderThanTtlWhileKeepingFreshOnes() throws Exception {
        Path stale = service.registerSession(tempRoot, "progress-stale-01", OWNER);
        Path fresh = service.registerSession(tempRoot, "progress-fresh-01", OWNER);
        Files.setLastModifiedTime(stale, FileTime.from(Instant.now().minusSeconds(7200)));

        service.purgeStaleFiles(tempRoot.resolve("cache").resolve("progress"), 3600_000L);

        assertFalse(Files.exists(stale), "File cũ hơn 1 giờ phải bị dọn");
        assertTrue(Files.exists(fresh), "File mới tạo phải được giữ lại");
    }

    @Test
    void enforcesOwnership404RejectsUnknownIdAndEnforcesSseCapacityCaps() throws Exception {
        AnalyzeProgressService capped = new AnalyzeProgressService(2, 1, 0L);
        try {
            String ownerProg = "progress-cap-0001";
            String strangerProg = "progress-cap-0002";
            String adminProg = "progress-cap-0003";
            capped.registerSession(tempRoot, ownerProg, OWNER);
            capped.registerSession(tempRoot, strangerProg, STRANGER);
            capped.registerSession(tempRoot, adminProg, ADMIN);

            // Phiên không tồn tại -> 404 (không mở emitter)
            AuthException missingEx = assertThrows(
                    AuthException.class,
                    () -> capped.openAuthorizedStream("non-existent-id-01", OWNER)
            );
            assertEquals(HttpStatus.NOT_FOUND, missingEx.getStatus());

            // Người lạ mở phiên của OWNER -> 404 (AD-2)
            AuthException strangerEx = assertThrows(
                    AuthException.class,
                    () -> capped.openAuthorizedStream(ownerProg, STRANGER)
            );
            assertEquals(HttpStatus.NOT_FOUND, strangerEx.getStatus());

            // Khách chưa đăng nhập mở phiên của OWNER -> 404
            AuthException anonEx = assertThrows(
                    AuthException.class,
                    () -> capped.openAuthorizedStream(ownerProg, null)
            );
            assertEquals(HttpStatus.NOT_FOUND, anonEx.getStatus());

            // Giới hạn mỗi chủ = 1 -> mở stream thứ 2 cho OWNER phải tự đóng stream cũ nhất
            SseEmitter s1 = capped.openAuthorizedStream(ownerProg, OWNER);
            assertNotNull(s1);
            assertEquals(1, capped.getActiveStreamCount());
            SseEmitter s2 = capped.openAuthorizedStream(ownerProg, OWNER);
            assertNotNull(s2);
            assertEquals(1, capped.getActiveStreamCount(), "Phải đóng emitter cũ nhất của cùng user khi chạm trần");

            // Mở thêm 1 stream của STRANGER -> đạt tổng giới hạn 2
            SseEmitter s3 = capped.openAuthorizedStream(strangerProg, STRANGER);
            assertNotNull(s3);
            assertEquals(2, capped.getActiveStreamCount());

            // Stream thứ 3 toàn hệ thống -> 503 SERVICE_UNAVAILABLE
            AuthException capEx = assertThrows(
                    AuthException.class,
                    () -> capped.openAuthorizedStream(adminProg, ADMIN)
            );
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, capEx.getStatus());
        } finally {
            capped.onShutdown();
        }
    }

    @Test
    void scheduledPollingSkipsTimestampOnlyUpdatesAndClosesOnDone() throws Exception {
        String id = "progress-poll-0001";
        Path file = service.registerSession(tempRoot, id, OWNER);

        AnalyzeProgressController controller = new AnalyzeProgressController(service);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(OWNER, null, List.of())
        );

        MvcResult mvcResult = mockMvc.perform(
                        get("/api/video/analyze-progress/" + id + "/stream")
                                .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();

        assertEquals(1, service.getActiveStreamCount());

        // Ghi mốc whisper 45% lần 1
        Files.writeString(
                file,
                "{\"status\":\"running\",\"stage\":\"whisper\",\"percent\":45.0,\"stageEnd\":70,\"message\":\"Đang bóc băng\",\"updatedAt\":1000.0}",
                StandardCharsets.UTF_8
        );
        service.pollActiveStreams();

        // Python ghi lại đúng 45% sau 5 giây (chỉ đổi updatedAt) -> KHÔNG được bắn trùng event:progress
        Files.writeString(
                file,
                "{\"status\":\"running\",\"stage\":\"whisper\",\"percent\":45.0,\"stageEnd\":70,\"message\":\"Đang bóc băng\",\"updatedAt\":1005.0}",
                StandardCharsets.UTF_8
        );
        service.pollActiveStreams();
        assertEquals(1, service.getActiveStreamCount());

        // Hoàn tất -> đẩy ngay done và tự gỡ stream
        service.markTerminal(id, file, true, "Hoàn tất SSE @Scheduled");
        assertEquals(0, service.getActiveStreamCount());

        mockMvc.perform(asyncDispatch(mvcResult))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")));

        String body = mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("event:progress"));
        assertTrue(body.contains("event:done"));
        assertTrue(body.contains("Hoàn tất SSE @Scheduled"));

        // Đếm số lần xuất hiện "percent":45.0 -> đúng 1 lần duy nhất (không gửi trùng do updatedAt)
        int count45 = body.split("\"percent\":45\\.0", -1).length - 1;
        assertEquals(1, count45, "Không được bắn trùng event:progress khi chỉ đổi updatedAt: " + body);
    }

    @Test
    void controllerReturns404JsonForStrangerEvenWithEventStreamAcceptHeaderAndAllowsAdmin() throws Exception {
        String id = "test-sse-auth-0001";
        Path file = service.registerSession(tempRoot, id, OWNER);
        service.markTerminal(id, file, true, "Xong");

        AnalyzeProgressController controller = new AnalyzeProgressController(service);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        // 1. Mã sai định dạng -> 400 JSON (ngay cả khi Accept: text/event-stream)
        mockMvc.perform(get("/api/video/analyze-progress/bad/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error.code").value("INVALID_PROGRESS_ID"));

        // 2. Người lạ -> 404 JSON (không phải 403 hay 406)
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(STRANGER, null, List.of())
        );
        mockMvc.perform(get("/api/video/analyze-progress/" + id + "/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error.code").value("PROGRESS_NOT_FOUND"));

        // 3. ADMIN -> 200 OK SSE
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(ADMIN, null, List.of())
        );
        MvcResult adminRes = mockMvc.perform(
                        get("/api/video/analyze-progress/" + id + "/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(adminRes)).andExpect(status().isOk());
        assertEquals(0, service.getActiveStreamCount());
    }

    @Test
    void ticketAuthFilterAuthenticatesSseTicketForAnalyzeProgressStream() throws Exception {
        AtomicReference<String> seenPurpose = new AtomicReference<>();
        AtomicReference<String> seenResource = new AtomicReference<>();

        TicketService stubTicketService = new TicketService(null, null) {
            @Override
            public AuthPrincipal consume(String rawTicket, String expectedPurpose, String expectedResourceId) {
                seenPurpose.set(expectedPurpose);
                seenResource.set(expectedResourceId);
                return OWNER;
            }
        };

        TicketAuthFilter filter = new TicketAuthFilter(stubTicketService);
        MockHttpServletRequest req = new MockHttpServletRequest(
                "GET",
                "/api/video/analyze-progress/550e8400-e29b-41d4-a716-446655440000/stream"
        );
        req.setParameter("ticket", "valid-sse-ticket-token");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        filter.doFilter(req, resp, new MockFilterChain());

        assertEquals(200, resp.getStatus());
        assertEquals("SSE", seenPurpose.get());
        assertEquals("550e8400-e29b-41d4-a716-446655440000", seenResource.get());
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(OWNER, SecurityContextHolder.getContext().getAuthentication().getPrincipal());

        // [Fix #1] URI không có progressId (/api/video/analyze-progress/stream) phải trả 401, KHÔNG nổ 500 StringIndexOutOfBounds
        SecurityContextHolder.clearContext();
        MockHttpServletRequest malformedReq = new MockHttpServletRequest(
                "GET",
                "/api/video/analyze-progress/stream"
        );
        malformedReq.setParameter("ticket", "valid-sse-ticket-token");
        MockHttpServletResponse malformedResp = new MockHttpServletResponse();
        assertDoesNotThrow(() -> filter.doFilter(malformedReq, malformedResp, new MockFilterChain()));
        assertEquals(401, malformedResp.getStatus());
    }

    @Test
    void adminCannotOverwriteAnotherUsersActiveSessionAndFailedWriteRollsBackSession() throws Exception {
        // [Fix #3] ADMIN không được vô tình ghi đè phiên đang chạy của OWNER
        String id = "progress-own-0001";
        Path ownerFile = service.registerSession(tempRoot, id, OWNER);
        assertNotNull(ownerFile);
        Files.writeString(
                ownerFile,
                "{\"status\":\"running\",\"stage\":\"whisper\",\"percent\":60.0,\"stageEnd\":70,\"message\":\"Đang chạy\",\"updatedAt\":500}",
                StandardCharsets.UTF_8
        );

        Path adminOverwrite = service.registerSession(tempRoot, id, ADMIN);
        assertNull(adminOverwrite, "ADMIN không được phép ghi đè progressId đang thuộc user khác");
        assertEquals(60.0, service.readSnapshot(ownerFile, null).percent(), 0.01);

        // [Fix #3] Nếu khởi tạo thư mục/tệp ném IOException -> phải rollback khỏi sessions map
        Path blockingFile = tempRoot.resolve("not_a_dir");
        Files.writeString(blockingFile, "block", StandardCharsets.UTF_8);
        String failedId = "progress-fail-0001";
        assertThrows(Exception.class, () -> service.registerSession(blockingFile, failedId, OWNER));
        assertThrows(
                AuthException.class,
                () -> service.openAuthorizedStream(failedId, OWNER),
                "Phiên lỗi ghi file không được tồn tại mồ côi trong sessions map"
        );
    }

    @Test
    void pollActiveStreamsIsolatesRuntimeExceptionSoOtherStreamsStillReceiveProgress() throws Exception {
        // [Fix #2] Một emitter ném RuntimeException không được làm hỏng vòng poll của các stream khác
        String brokenId = "progress-brk-0001";
        String healthyId = "progress-hlth-0001";
        Path brokenFile = service.registerSession(tempRoot, brokenId, OWNER);
        Path healthyFile = service.registerSession(tempRoot, healthyId, STRANGER);

        // Tạo emitter bị hỏng bằng cách mở stream rồi cho file của brokenId không đổi,
        // và kiểm tra healthy stream vẫn nhận được cập nhật + hoàn tất khi một stream khác gặp lỗi runtime
        SseEmitter healthyEmitter = service.openAuthorizedStream(healthyId, STRANGER);
        assertNotNull(healthyEmitter);

        // Tiêm một ActiveStream có emitter ném RuntimeException (khác IllegalStateException) khi send()
        SseEmitter failingEmitter = new SseEmitter(5_000L) {
            @Override
            public void send(SseEventBuilder builder) {
                throw new RuntimeException("Simulated Tomcat ResponseFacade recycled");
            }
        };
        var activeField = AnalyzeProgressService.class.getDeclaredField("activeStreams");
        activeField.setAccessible(true);
        var activeClass = Class.forName("com.autocut.service.AnalyzeProgressService$ActiveStream");
        var ctor = activeClass.getDeclaredConstructor(String.class, Path.class, String.class, SseEmitter.class, long.class);
        ctor.setAccessible(true);
        Object brokenStream = ctor.newInstance(brokenId, brokenFile, "user:101", failingEmitter, System.currentTimeMillis());
        java.util.Set.class.getMethod("add", Object.class).invoke(activeField.get(service), brokenStream);

        assertEquals(2, service.getActiveStreamCount());
        Files.writeString(
                healthyFile,
                "{\"status\":\"done\",\"stage\":\"done\",\"percent\":100.0,\"stageEnd\":100.0,\"message\":\"Healthy xong\",\"updatedAt\":900}",
                StandardCharsets.UTF_8
        );

        assertDoesNotThrow(() -> service.pollActiveStreams(),
                "RuntimeException từ 1 stream lỗi không được làm sập vòng @Scheduled");
        assertEquals(0, service.getActiveStreamCount(),
                "Cả stream hỏng (bị đóng) lẫn stream khỏe (đã done) đều phải được gỡ sạch");
    }
}
