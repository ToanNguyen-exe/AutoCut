package com.autocut.service;

import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.video.SafePaths;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Đọc tệp JSON tiến độ mà Python AI ghi định kỳ mỗi 5 giây (`cache/progress/<progressId>.json`)
 * và đẩy chủ động lên trình duyệt qua Server-Sent Events ({@link SseEmitter}).
 *
 * <p>Tuân thủ đầy đủ quy chuẩn dự án:
 * <ul>
 *   <li><b>AD-10:</b> KHÔNG tự tạo {@code ExecutorService} / {@code ScheduledExecutorService};
 *       mọi lịch quét SSE và dọn tệp dùng {@code @Scheduled} của Spring.</li>
 *   <li><b>F02 / AD-2:</b> Gắn chủ sở hữu ({@code ownerId}) cho mỗi {@code progressId};
 *       người lạ hoặc phiên không tồn tại luôn nhận 404 {@code PROGRESS_NOT_FOUND}
 *       và không thể ghi đè phiên đang chạy của người khác.</li>
 *   <li><b>F04:</b> Chặn Path Traversal qua regex chặt + {@link SafePaths#resolveWithin(Path, String)}.</li>
 *   <li><b>F10:</b> Giới hạn tối đa kết nối SSE toàn hệ thống (500, vượt trả 503) và mỗi người dùng
 *       (10, tự đóng kết nối cũ nhất); chỉ đẩy {@code event:progress} khi trạng thái hiển thị
 *       thực sự thay đổi (giữ sống bằng heartbeat {@code : ping}).</li>
 * </ul>
 */
@Service
public class AnalyzeProgressService {

    private static final Logger log = LoggerFactory.getLogger(AnalyzeProgressService.class);

    private static final Pattern PROGRESS_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9-]{8,64}$");

    /**
     * Trần thời gian sống của một kênh SSE, tính bằng mili giây.
     *
     * <p>Mặc định 60 phút vì video bài giảng dài (2 giờ) mất 8–14 phút mới phân tích
     * xong; trần 10 phút cũ làm emitter đóng giữa chừng. Đặt qua
     * {@code autocut.analyze.sse-timeout-minutes}.
     */
    public static final long DEFAULT_SSE_TIMEOUT_MS = 60 * 60 * 1_000L;
    public static final long HEARTBEAT_INTERVAL_MS = 15_000L;
    public static final long STALE_FILE_TTL_MS = 60 * 60 * 1_000L;
    public static final long FINISHED_CLEANUP_DELAY_MS = 45_000L;
    public static final int DEFAULT_MAX_GLOBAL_STREAMS = 500;
    public static final int DEFAULT_MAX_STREAMS_PER_OWNER = 10;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ConcurrentHashMap<String, ProgressSession> sessions = new ConcurrentHashMap<>();
    private final Set<ActiveStream> activeStreams = ConcurrentHashMap.newKeySet();
    private final Set<Path> knownProgressDirs = ConcurrentHashMap.newKeySet();
    private final Object streamCapacityLock = new Object();

    private final int maxGlobalStreams;
    private final int maxStreamsPerOwner;
    private final long finishedCleanupDelayMs;
    private volatile long sseTimeoutMs = DEFAULT_SSE_TIMEOUT_MS;

    public AnalyzeProgressService() {
        this(DEFAULT_MAX_GLOBAL_STREAMS, DEFAULT_MAX_STREAMS_PER_OWNER, FINISHED_CLEANUP_DELAY_MS);
    }

    AnalyzeProgressService(int maxGlobalStreams, int maxStreamsPerOwner, long finishedCleanupDelayMs) {
        this.maxGlobalStreams = Math.max(1, maxGlobalStreams);
        this.maxStreamsPerOwner = Math.max(1, maxStreamsPerOwner);
        this.finishedCleanupDelayMs = Math.max(0L, finishedCleanupDelayMs);
    }

    /**
     * Đặt trần thời gian sống của kênh SSE theo phút, đọc từ
     * {@code autocut.analyze.sse-timeout-minutes}.
     *
     * <p>Dùng setter để {@link com.autocut.config.AnalyzeConfig} tiêm được mà không phải
     * thêm tham số constructor (đã có sẵn constructor cho test).
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSseTimeoutMinutes(
            @org.springframework.beans.factory.annotation.Value("${autocut.analyze.sse-timeout-minutes:60}")
            long sseTimeoutMinutes) {
        this.sseTimeoutMs = Math.max(1L, sseTimeoutMinutes) * 60_000L;
        log.info("[SSE] Trần thời gian kênh tiến trình: {} phút", Math.max(1L, sseTimeoutMinutes));
    }

    /** Trần thời gian sống hiện hành của kênh SSE (mili giây) — dùng cho test. */
    public long getSseTimeoutMs() {
        return sseTimeoutMs;
    }

    public int getActiveStreamCount() {
        return activeStreams.size();
    }

    public int getTrackedSessionCount() {
        return sessions.size();
    }

    public record ProgressSnapshot(
            String status,
            String stage,
            double percent,
            double stageEnd,
            String message,
            double updatedAt
    ) {
        /**
         * Chỉ so sánh các trường hiển thị (bỏ qua {@code updatedAt}) để nhịp ghi heartbeat 5s
         * của Python khi % chưa đổi không bắn trùng sự kiện làm reset Sub-stage Creep ở Frontend.
         */
        public boolean hasSameVisibleState(ProgressSnapshot other) {
            if (other == null) {
                return false;
            }
            return Objects.equals(status, other.status)
                    && Objects.equals(stage, other.stage)
                    && Double.compare(percent, other.percent) == 0
                    && Double.compare(stageEnd, other.stageEnd) == 0
                    && Objects.equals(message, other.message);
        }
    }

    private static final class ProgressSession {
        final String progressId;
        final Path progressFile;
        final Long ownerId;
        final long createdAtMs;
        final AtomicLong cleanupAtMs = new AtomicLong(0L);

        ProgressSession(String progressId, Path progressFile, Long ownerId, long createdAtMs) {
            this.progressId = progressId;
            this.progressFile = progressFile;
            this.ownerId = ownerId;
            this.createdAtMs = createdAtMs;
        }
    }

    private static final class ActiveStream {
        final String progressId;
        final Path progressFile;
        final String ownerKey;
        final SseEmitter emitter;
        final long openedAtMs;
        final AtomicBoolean closed = new AtomicBoolean(false);
        final AtomicReference<ProgressSnapshot> lastSent = new AtomicReference<>(null);
        final AtomicLong lastActivityMs;

        ActiveStream(String progressId, Path progressFile, String ownerKey, SseEmitter emitter, long nowMs) {
            this.progressId = progressId;
            this.progressFile = progressFile;
            this.ownerKey = ownerKey;
            this.emitter = emitter;
            this.openedAtMs = nowMs;
            this.lastActivityMs = new AtomicLong(nowMs);
        }
    }

    public boolean isValidProgressId(String progressId) {
        return progressId != null && PROGRESS_ID_PATTERN.matcher(progressId).matches();
    }

    public Path resolveProgressFile(Path projectRoot, String progressId) {
        if (!isValidProgressId(progressId)) {
            throw new IllegalArgumentException("Mã tiến trình (progressId) không hợp lệ.");
        }
        Path progressDir = projectRoot.resolve("cache").resolve("progress");
        return SafePaths.resolveWithin(progressDir, progressId + ".json");
    }

    public ProgressSnapshot startingSnapshot() {
        return new ProgressSnapshot(
                "running",
                "probe",
                2.0,
                5.0,
                "Đang khởi tạo tiến trình phân tích AI...",
                Instant.now().toEpochMilli() / 1000.0
        );
    }

    /**
     * Đăng ký phiên tiến độ mới gắn chủ sở hữu ({@code principal}) và khởi tạo tệp JSON ban đầu.
     *
     * <p>Chống chiếm đoạt phiên: nếu {@code progressId} đang tồn tại và thuộc người dùng khác,
     * tuyệt đối không ghi đè tệp của họ mà ghi log cảnh báo và trả {@code null}.
     */
    public Path registerSession(Path projectRoot, String progressId, AuthPrincipal principal) throws IOException {
        if (!isValidProgressId(progressId)) {
            return null;
        }
        Path file = resolveProgressFile(projectRoot, progressId);
        Path dir = file.getParent();
        Long callerId = principal != null ? principal.userId() : null;
        long nowMs = System.currentTimeMillis();

        AtomicBoolean rejected = new AtomicBoolean(false);
        ProgressSession created = new ProgressSession(progressId, file, callerId, nowMs);
        sessions.compute(progressId, (id, existing) -> {
            // Chỉ cho phép ghi đè nếu cùng đúng chủ sở hữu (kể cả ADMIN cũng không vô tình ghi đè phiên user khác)
            if (existing != null && !Objects.equals(existing.ownerId, callerId)) {
                rejected.set(true);
                return existing;
            }
            return created;
        });

        if (rejected.get()) {
            log.warn("Từ chối ghi đè progressId '{}' vì đang thuộc chủ sở hữu khác (caller={}).",
                    progressId, callerId);
            return null;
        }

        try {
            if (dir != null) {
                Files.createDirectories(dir);
                knownProgressDirs.add(dir);
                purgeStaleFiles(dir, STALE_FILE_TTL_MS);
            }
            writeAtomic(file, startingSnapshot());
            return file;
        } catch (IOException ex) {
            sessions.remove(progressId, created);
            throw ex;
        }
    }

    public ProgressSnapshot readSnapshot(Path progressFile, ProgressSnapshot fallback) {
        ProgressSnapshot safeFallback = fallback != null ? fallback : startingSnapshot();
        if (progressFile == null || !Files.exists(progressFile)) {
            return safeFallback;
        }
        try {
            String raw = Files.readString(progressFile, StandardCharsets.UTF_8);
            if (raw == null || raw.isBlank()) {
                return safeFallback;
            }
            JsonNode node = objectMapper.readTree(raw);
            if (node == null || !node.isObject()) {
                return safeFallback;
            }
            String status = textOrDefault(node, "status", safeFallback.status());
            String stage = textOrDefault(node, "stage", safeFallback.stage());
            double percent = numberOrDefault(node, "percent", safeFallback.percent());
            double stageEnd = numberOrDefault(node, "stageEnd", safeFallback.stageEnd());
            String message = textOrDefault(node, "message", safeFallback.message());
            double updatedAt = numberOrDefault(node, "updatedAt", safeFallback.updatedAt());

            if (!"error".equals(status) && !"done".equals(status)) {
                percent = Math.max(safeFallback.percent(), Math.min(99.0, percent));
            }
            return new ProgressSnapshot(status, stage, percent, stageEnd, message, updatedAt);
        } catch (IOException ex) {
            // Lỗi đọc/parse thoáng qua khi Python đang os.replace trên Windows -> giữ nguyên mốc gần nhất
            log.debug("Bỏ qua lỗi đọc tạm file tiến độ {}: {}", progressFile.getFileName(), ex.getMessage());
            return safeFallback;
        }
    }

    public void markTerminal(String progressId, Path progressFile, boolean success, String message) {
        Path target = progressFile;
        if (target == null && progressId != null) {
            ProgressSession session = sessions.get(progressId);
            if (session != null) {
                target = session.progressFile;
            }
        }
        if (target == null) {
            return;
        }
        ProgressSnapshot current = readSnapshot(target, startingSnapshot());
        String safeMsg = (message != null && !message.isBlank()) ? message.trim() : current.message();
        ProgressSnapshot terminal = success
                ? new ProgressSnapshot(
                "done",
                "done",
                100.0,
                100.0,
                safeMsg,
                Instant.now().toEpochMilli() / 1000.0
        )
                : new ProgressSnapshot(
                "error",
                current.stage(),
                Math.min(99.0, current.percent()),
                current.stageEnd(),
                safeMsg,
                Instant.now().toEpochMilli() / 1000.0
        );
        try {
            writeAtomic(target, terminal);
        } catch (IOException ex) {
            log.warn("Không thể ghi trạng thái kết thúc cho {}: {}", target.getFileName(), ex.getMessage());
        }
        // Đẩy ngay trạng thái terminal cho các stream đang theo dõi phiên này (không phải chờ nhịp poll kế tiếp)
        if (progressId != null) {
            for (ActiveStream stream : activeStreams) {
                if (progressId.equals(stream.progressId)) {
                    pollSingleStream(stream);
                }
            }
        }
    }

    public void scheduleCleanup(String progressId) {
        if (progressId == null || progressId.isBlank()) {
            return;
        }
        ProgressSession session = sessions.get(progressId);
        if (session != null) {
            long dueAt = System.currentTimeMillis() + finishedCleanupDelayMs;
            session.cleanupAtMs.set(dueAt);
        }
    }

    /**
     * Mở kênh SSE có kiểm quyền F02/AD-2 và giới hạn số kết nối đồng thời F10.
     *
     * <p>Thời gian sống lấy từ {@code autocut.analyze.sse-timeout-minutes} (mặc định 60
     * phút). Bản cũ hard-code 10 phút: video 2 giờ phân tích mất 8–14 phút nên emitter
     * tự đóng giữa chừng, trình duyệt thấy stream đứt và hiện "đã dừng" trong khi máy
     * chủ vẫn đang chạy. Heartbeat {@code : ping} 15 giây đã giữ kết nối sống, nên
     * trần thời gian chỉ cần đủ rộng chứ không phải để chống treo.
     *
     * @throws AuthException 400 nếu {@code progressId} sai định dạng, 404 nếu phiên không tồn tại
     *                       hoặc không thuộc người gọi, 503 nếu máy chủ chạm trần kết nối SSE.
     */
    public SseEmitter openAuthorizedStream(String progressId, AuthPrincipal principal) {
        return openAuthorizedStream(progressId, principal, sseTimeoutMs);
    }

    SseEmitter openAuthorizedStream(String progressId, AuthPrincipal principal, long timeoutMs) {
        if (!isValidProgressId(progressId)) {
            throw new AuthException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PROGRESS_ID",
                    "Mã tiến trình không hợp lệ."
            );
        }

        ProgressSession session = sessions.get(progressId);
        if (session == null || !canAccessSession(session, principal)) {
            // AD-2: không để lộ phiên có tồn tại hay không -> luôn trả 404
            throw new AuthException(
                    HttpStatus.NOT_FOUND,
                    "PROGRESS_NOT_FOUND",
                    "Không tìm thấy tiến trình phân tích."
            );
        }

        String ownerKey = ownerKeyOf(principal);
        long safeTimeoutMs = Math.max(1_000L, timeoutMs);
        SseEmitter emitter = new SseEmitter(safeTimeoutMs);
        ActiveStream stream = new ActiveStream(
                progressId,
                session.progressFile,
                ownerKey,
                emitter,
                System.currentTimeMillis()
        );

        synchronized (streamCapacityLock) {
            evictExcessOwnerStreams(ownerKey);
            if (activeStreams.size() >= maxGlobalStreams) {
                throw new AuthException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "SSE_CAPACITY_EXCEEDED",
                        "Hệ thống đang có quá nhiều kết nối theo dõi tiến độ. Vui lòng thử lại sau."
                );
            }
            activeStreams.add(stream);
        }

        Runnable cleanup = () -> closeStream(stream, false);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> closeStream(stream, true));
        emitter.onError(err -> {
            if (err != null) {
                log.debug("Kết nối SSE tiến độ '{}' gặp lỗi: {}", progressId, err.getMessage());
            }
            closeStream(stream, false);
        });

        // Gửi ngay trạng thái hiện tại khi vừa kết nối
        pollSingleStream(stream);
        return emitter;
    }

    /**
     * AD-10: dùng {@code @Scheduled} của Spring thay vì tự khởi tạo {@code ScheduledExecutorService}.
     */
    @Scheduled(fixedDelayString = "${autocut.progress.poll-interval-ms:1500}")
    public void pollActiveStreams() {
        if (activeStreams.isEmpty()) {
            return;
        }
        for (ActiveStream stream : List.copyOf(activeStreams)) {
            pollSingleStream(stream);
        }
    }

    /**
     * AD-10: dọn tệp tiến độ đã kết thúc quá hạn và các tệp mồ côi cũ hơn 1 giờ bằng {@code @Scheduled}.
     */
    @Scheduled(fixedDelayString = "${autocut.progress.cleanup-interval-ms:30000}")
    public void cleanupExpiredSessions() {
        long nowMs = System.currentTimeMillis();
        for (Map.Entry<String, ProgressSession> entry : List.copyOf(sessions.entrySet())) {
            ProgressSession session = entry.getValue();
            long cleanupAt = session.cleanupAtMs.get();
            boolean finishedAndDue = cleanupAt > 0L && nowMs >= cleanupAt;
            boolean expiredByTtl = (nowMs - session.createdAtMs) >= STALE_FILE_TTL_MS;
            if (!finishedAndDue && !expiredByTtl) {
                continue;
            }
            sessions.remove(entry.getKey(), session);
            try {
                Files.deleteIfExists(session.progressFile);
            } catch (IOException ex) {
                log.debug("Chưa thể xóa tệp tiến độ {}: {}", session.progressFile.getFileName(), ex.getMessage());
            }
        }
        for (Path dir : List.copyOf(knownProgressDirs)) {
            purgeStaleFiles(dir, STALE_FILE_TTL_MS);
        }
    }

    public void purgeStaleFiles(Path progressDir, long ttlMs) {
        if (progressDir == null || !Files.isDirectory(progressDir)) {
            return;
        }
        long cutoffMs = System.currentTimeMillis() - Math.max(0L, ttlMs);
        try (var stream = Files.list(progressDir)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".json")).forEach(p -> {
                try {
                    if (Files.getLastModifiedTime(p).toMillis() < cutoffMs) {
                        Files.deleteIfExists(p);
                    }
                } catch (IOException ex) {
                    log.debug("Bỏ qua tệp tiến độ đang bị khóa {}: {}", p.getFileName(), ex.getMessage());
                }
            });
        } catch (IOException ex) {
            log.debug("Không thể duyệt thư mục tiến độ {}: {}", progressDir, ex.getMessage());
        }
    }

    @PreDestroy
    public void onShutdown() {
        for (ActiveStream stream : List.copyOf(activeStreams)) {
            closeStream(stream, true);
        }
    }

    private void pollSingleStream(ActiveStream stream) {
        if (stream.closed.get()) {
            activeStreams.remove(stream);
            return;
        }
        // Đồng bộ theo từng stream để markTerminal() và @Scheduled không gửi trùng khung SSE
        synchronized (stream) {
            if (stream.closed.get()) {
                activeStreams.remove(stream);
                return;
            }
            try {
                ProgressSnapshot prev = stream.lastSent.get();
                ProgressSnapshot current = readSnapshot(stream.progressFile, prev);
                long nowMs = System.currentTimeMillis();

                boolean visibleChanged = prev == null || !current.hasSameVisibleState(prev);
                if (visibleChanged) {
                    stream.lastSent.set(current);
                    stream.lastActivityMs.set(nowMs);
                    stream.emitter.send(SseEmitter.event()
                            .name("progress")
                            .data(toPayload(current), MediaType.APPLICATION_JSON));

                    if ("done".equals(current.status())) {
                        stream.emitter.send(SseEmitter.event()
                                .name("done")
                                .data(toPayload(current), MediaType.APPLICATION_JSON));
                        closeStream(stream, true);
                        return;
                    }
                    if ("error".equals(current.status())) {
                        stream.emitter.send(SseEmitter.event()
                                .name("error")
                                .data(toPayload(current), MediaType.APPLICATION_JSON));
                        closeStream(stream, true);
                        return;
                    }
                } else if (nowMs - stream.lastActivityMs.get() >= HEARTBEAT_INTERVAL_MS) {
                    stream.lastActivityMs.set(nowMs);
                    stream.emitter.send(SseEmitter.event().comment("ping"));
                }
            } catch (IOException | RuntimeException ex) {
                log.debug("Đóng kênh SSE tiến độ '{}' do lỗi gửi hoặc ngắt kết nối: {}",
                        stream.progressId, ex.getMessage());
                closeStream(stream, true);
            }
        }
    }

    private void evictExcessOwnerStreams(String ownerKey) {
        List<ActiveStream> owned = activeStreams.stream()
                .filter(s -> !s.closed.get() && ownerKey.equals(s.ownerKey))
                .sorted(Comparator.comparingLong(s -> s.openedAtMs))
                .toList();
        int toEvict = owned.size() - maxStreamsPerOwner + 1;
        for (int i = 0; i < toEvict && i < owned.size(); i++) {
            ActiveStream oldest = owned.get(i);
            log.debug("Đóng kết nối SSE cũ nhất của '{}' để giữ giới hạn {} kết nối/người dùng.",
                    ownerKey, maxStreamsPerOwner);
            closeStream(oldest, true);
        }
    }

    private void closeStream(ActiveStream stream, boolean completeEmitter) {
        if (!stream.closed.compareAndSet(false, true)) {
            activeStreams.remove(stream);
            return;
        }
        activeStreams.remove(stream);
        if (completeEmitter) {
            try {
                stream.emitter.complete();
            } catch (IllegalStateException ex) {
                log.debug("SseEmitter cho '{}' đã hoàn tất trước đó: {}", stream.progressId, ex.getMessage());
            }
        }
    }

    private static boolean canAccessSession(ProgressSession session, AuthPrincipal principal) {
        if (isSystemAdmin(principal)) {
            return true;
        }
        if (session.ownerId != null) {
            return principal != null && session.ownerId.equals(principal.userId());
        }
        // Phiên do khách (chưa đăng nhập) tạo chỉ cho phép khách (principal == null) truy cập
        return principal == null;
    }

    private static boolean isSystemAdmin(AuthPrincipal principal) {
        return principal != null && "ADMIN".equalsIgnoreCase(principal.role());
    }

    private static String ownerKeyOf(AuthPrincipal principal) {
        if (principal != null && principal.userId() != null) {
            return "user:" + principal.userId();
        }
        return "guest";
    }

    private void writeAtomic(Path target, ProgressSnapshot snapshot) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = target.resolveSibling("." + target.getFileName() + "." + System.nanoTime() + ".tmp");
        try {
            String json = objectMapper.writeValueAsString(toPayload(snapshot));
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                log.debug("Hệ thống tệp không hỗ trợ ATOMIC_MOVE cho {}, dùng REPLACE_EXISTING: {}",
                        target.getFileName(), ex.getMessage());
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ex) {
                log.debug("Không thể xóa tệp tạm {}: {}", tmp.getFileName(), ex.getMessage());
            }
        }
    }

    private static Map<String, Object> toPayload(ProgressSnapshot s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("status", s.status());
        map.put("stage", s.stage());
        map.put("percent", s.percent());
        map.put("stageEnd", s.stageEnd());
        map.put("message", s.message());
        map.put("updatedAt", s.updatedAt());
        return map;
    }

    private static String textOrDefault(JsonNode node, String field, String fallback) {
        JsonNode val = node.get(field);
        return (val != null && val.isTextual() && !val.asText().isBlank()) ? val.asText() : fallback;
    }

    private static double numberOrDefault(JsonNode node, String field, double fallback) {
        JsonNode val = node.get(field);
        return (val != null && val.isNumber() && Double.isFinite(val.asDouble())) ? val.asDouble() : fallback;
    }
}
