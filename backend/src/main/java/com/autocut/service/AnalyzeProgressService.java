package com.autocut.service;

import com.autocut.video.SafePaths;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Đọc tệp JSON tiến độ mà Python AI ghi định kỳ mỗi 5 giây (`cache/progress/<progressId>.json`)
 * và đẩy chủ động lên trình duyệt qua Server-Sent Events ({@link SseEmitter}).
 *
 * <p>Đảm bảo:
 * <ul>
 *   <li>Chặn Path Traversal qua regex chặt + {@link SafePaths#resolveWithin(Path, String)} (F04).</li>
 *   <li>Chịu lỗi đọc tạm thời khi Windows đang đổi tên tệp atomic (giữ nguyên snapshot gần nhất).</li>
 *   <li>Tự gửi heartbeat `: ping` mỗi 15 giây, tự đóng kết nối khi gặp {@code done}/{@code error}
 *       và tự dọn tệp cũ sau khi hoàn tất.</li>
 * </ul>
 */
@Service
public class AnalyzeProgressService {

    private static final Logger log = LoggerFactory.getLogger(AnalyzeProgressService.class);

    private static final Pattern PROGRESS_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9-]{8,64}$");
    public static final long DEFAULT_POLL_INTERVAL_MS = 1_500L;
    public static final long DEFAULT_SSE_TIMEOUT_MS = 10 * 60 * 1_000L;
    private static final long HEARTBEAT_INTERVAL_MS = 15_000L;
    private static final long STALE_FILE_TTL_MS = 60 * 60 * 1_000L;
    private static final long FINISHED_CLEANUP_DELAY_SEC = 45L;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicInteger activeStreams = new AtomicInteger(0);
    private volatile ScheduledExecutorService scheduler;

    public int getActiveStreamCount() {
        return activeStreams.get();
    }

    public record ProgressSnapshot(
            String status,
            String stage,
            double percent,
            double stageEnd,
            String message,
            double updatedAt
    ) {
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

    public Path prepareProgressFile(Path projectRoot, String progressId) throws IOException {
        Path file = resolveProgressFile(projectRoot, progressId);
        Path dir = file.getParent();
        if (dir != null) {
            Files.createDirectories(dir);
            purgeStaleFiles(dir, STALE_FILE_TTL_MS);
        }
        writeAtomic(file, startingSnapshot());
        return file;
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
            log.debug("Bo qua loi doc tam file tien do {}: {}", progressFile.getFileName(), ex.getMessage());
            return safeFallback;
        }
    }

    public void markTerminal(Path progressFile, boolean success, String message) {
        if (progressFile == null) {
            return;
        }
        ProgressSnapshot current = readSnapshot(progressFile, startingSnapshot());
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
            writeAtomic(progressFile, terminal);
        } catch (IOException ex) {
            log.debug("Khong the ghi trang thai ket thuc cho {}: {}", progressFile.getFileName(), ex.getMessage());
        }
    }

    public void scheduleCleanup(Path progressFile) {
        if (progressFile == null) {
            return;
        }
        try {
            getScheduler().schedule(() -> {
                try {
                    Files.deleteIfExists(progressFile);
                } catch (IOException ignored) {
                    // File sẽ được purgeStaleFiles dọn ở lượt kế tiếp
                }
            }, FINISHED_CLEANUP_DELAY_SEC, TimeUnit.SECONDS);
        } catch (RuntimeException ignored) {
            // Scheduler đã shutdown khi app dừng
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
                } catch (IOException ignored) {
                    // Bỏ qua file đang được tiến trình khác giữ
                }
            });
        } catch (IOException ignored) {
            // Bỏ qua nếu thư mục chưa sẵn sàng
        }
    }

    public SseEmitter openStream(Path progressFile) {
        return openStream(progressFile, DEFAULT_POLL_INTERVAL_MS, DEFAULT_SSE_TIMEOUT_MS);
    }

    public SseEmitter openStream(Path progressFile, long pollIntervalMs, long timeoutMs) {
        long safePollMs = Math.max(25L, pollIntervalMs);
        long safeTimeoutMs = Math.max(1_000L, timeoutMs);
        SseEmitter emitter = new SseEmitter(safeTimeoutMs);

        AtomicBoolean closed = new AtomicBoolean(false);
        AtomicReference<ProgressSnapshot> lastSent = new AtomicReference<>(null);
        AtomicLong lastActivityMs = new AtomicLong(System.currentTimeMillis());
        AtomicReference<ScheduledFuture<?>> taskRef = new AtomicReference<>(null);
        activeStreams.incrementAndGet();

        Runnable stopTask = () -> {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            activeStreams.decrementAndGet();
            ScheduledFuture<?> f = taskRef.getAndSet(null);
            if (f != null) {
                f.cancel(false);
            }
        };

        emitter.onCompletion(stopTask);
        emitter.onTimeout(() -> {
            stopTask.run();
            emitter.complete();
        });
        emitter.onError(err -> stopTask.run());

        Runnable pollOnce = () -> {
            if (closed.get()) {
                return;
            }
            try {
                ProgressSnapshot prev = lastSent.get();
                ProgressSnapshot current = readSnapshot(progressFile, prev);
                long nowMs = System.currentTimeMillis();

                boolean changed = prev == null || !current.equals(prev);
                if (changed) {
                    lastSent.set(current);
                    lastActivityMs.set(nowMs);
                    emitter.send(SseEmitter.event()
                            .name("progress")
                            .data(toPayload(current), MediaType.APPLICATION_JSON));

                    if ("done".equals(current.status())) {
                        emitter.send(SseEmitter.event()
                                .name("done")
                                .data(toPayload(current), MediaType.APPLICATION_JSON));
                        stopTask.run();
                        emitter.complete();
                        return;
                    }
                    if ("error".equals(current.status())) {
                        emitter.send(SseEmitter.event()
                                .name("error")
                                .data(toPayload(current), MediaType.APPLICATION_JSON));
                        stopTask.run();
                        emitter.complete();
                        return;
                    }
                } else if (nowMs - lastActivityMs.get() >= HEARTBEAT_INTERVAL_MS) {
                    lastActivityMs.set(nowMs);
                    emitter.send(SseEmitter.event().comment("ping"));
                }
            } catch (IOException | IllegalStateException ex) {
                // Client đóng tab hoặc kết nối SSE bị ngắt -> dừng task sạch sẽ
                stopTask.run();
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // Đã hoàn tất
                }
            }
        };

        // Gửi ngay trạng thái hiện tại ngay khi mở stream
        pollOnce.run();
        if (!closed.get()) {
            ScheduledFuture<?> future = getScheduler().scheduleWithFixedDelay(
                    pollOnce,
                    safePollMs,
                    safePollMs,
                    TimeUnit.MILLISECONDS
            );
            taskRef.set(future);
            if (closed.get()) {
                future.cancel(false);
            }
        }

        return emitter;
    }

    @PreDestroy
    public void shutdown() {
        ScheduledExecutorService exec = this.scheduler;
        if (exec != null) {
            this.scheduler = null;
            exec.shutdownNow();
        }
    }

    private ScheduledExecutorService getScheduler() {
        ScheduledExecutorService current = this.scheduler;
        if (current != null && !current.isShutdown()) {
            return current;
        }
        synchronized (this) {
            if (this.scheduler == null || this.scheduler.isShutdown()) {
                this.scheduler = Executors.newScheduledThreadPool(2, r -> {
                    Thread t = new Thread(r, "autocut-analyze-progress-sse");
                    t.setDaemon(true);
                    return t;
                });
            }
            return this.scheduler;
        }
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
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // Bỏ qua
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
