package com.autocut.audit;

import com.autocut.auth.AuthPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * API ghi nhật ký dùng trong toàn ứng dụng (F08).
 *
 * <p>Ba bước: (1) chụp actor/IP/UA ngay tại luồng đang chạy, (2) che dữ liệu nhạy
 * cảm trong metadata, (3) chuyển sang {@link AuditWriter} để ghi ở transaction
 * riêng. Không được đảo thứ tự: bước 1 phải xảy ra đồng bộ, vì sau khi trả
 * response thì {@code SecurityContext} đã bị xoá.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    /** Giá trị thay thế cho mọi trường bị cấm. */
    public static final String MASKED = "[REDACTED]";

    /**
     * Từ khoá nhận diện trường nhạy cảm — so khớp theo "chứa", không phân biệt
     * hoa thường, để bắt cả {@code userPasswordHash} và {@code api_key_v2}.
     */
    private static final Set<String> FORBIDDEN_KEY_PARTS = Set.of(
            "password", "passwd", "token", "secret", "apikey", "api_key",
            "credential", "authorization", "cookie", "phone", "otp", "private"
    );

    private final AuditWriter writer;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** Constructor cho Spring — dùng bean Clock sẵn có của ứng dụng. */
    @org.springframework.beans.factory.annotation.Autowired
    public AuditService(AuditWriter writer, Clock clock) {
        this(writer, new ObjectMapper(), clock);
    }

    /** Constructor tiện cho test, dùng đồng hồ hệ thống. */
    public AuditService(AuditWriter writer) {
        this(writer, new ObjectMapper(), Clock.systemUTC());
    }

    public AuditService(AuditWriter writer, ObjectMapper objectMapper, Clock clock) {
        this.writer = writer;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /** Ai đang thực hiện hành động. Chụp sẵn để dùng được ở luồng nền. */
    public record Actor(Long userId, String email) {

        /** Tác nhân hệ thống (cron, khởi động, job dọn dẹp). */
        public static Actor system() {
            return new Actor(null, "system");
        }

        /** Người dùng đã biết id nhưng không có request (job nền của họ). */
        public static Actor of(Long userId, String email) {
            return new Actor(userId, email);
        }

        /** Người chưa xác thực — ví dụ đăng nhập sai, chỉ biết email đã thử. */
        public static Actor anonymous(String attemptedEmail) {
            return new Actor(null, attemptedEmail);
        }

        static Actor from(AuthPrincipal principal) {
            if (principal == null) {
                return new Actor(null, "guest");
            }
            return new Actor(principal.userId(), principal.email());
        }
    }

    // ---------------------------------------------------------------- ghi nhật ký

    /** Ghi với actor lấy từ {@code SecurityContext}. */
    public void record(AuthPrincipal principal, AuditAction action, String targetType,
                       Object targetId, Map<String, Object> metadata) {
        record(Actor.from(principal), action, targetType, targetId, metadata);
    }

    /** Ghi với actor lấy từ {@code SecurityContext}, kết quả thành công. */
    public void record(AuthPrincipal principal, AuditAction action, String targetType, Object targetId) {
        record(principal, action, targetType, targetId, Map.of());
    }

    /**
     * Ghi với actor chụp sẵn. Dùng cho luồng nền.
     *
     * <p>Không ném ra ngoài trong bất kỳ trường hợp nào (FR-5).
     */
    public void record(Actor actor, AuditAction action, String targetType,
                       Object targetId, Map<String, Object> metadata) {
        writeEvent(actor, action, targetType, targetId, "SUCCESS", metadata);
    }

    /** Ghi nhật ký thất bại (AC-2: đăng nhập sai phải ghi nhận). */
    public void recordFailure(Actor actor, AuditAction action, String targetType,
                              Object targetId, Map<String, Object> metadata) {
        writeEvent(actor, action, targetType, targetId, "FAILURE", metadata);
    }

    private void writeEvent(Actor actor, AuditAction action, String targetType,
                            Object targetId, String outcome, Map<String, Object> metadata) {
        try {
            Actor safeActor = actor == null ? Actor.system() : actor;
            AuditEvent event = new AuditEvent(
                    clock.instant(),
                    safeActor.userId(),
                    safeActor.email(),
                    action,
                    targetType,
                    targetId == null ? null : String.valueOf(targetId),
                    outcome,
                    currentIp(),
                    currentUserAgent(),
                    serialize(maskForLog(metadata))
            );
            writer.write(event);
        } catch (Exception e) {
            // Ghi nhật ký hỏng không được làm hỏng thao tác chính (FR-5).
            log.error("Không ghi được nhật ký action={} — {}", action, e.getMessage(), e);
        }
    }

    // ---------------------------------------------------------------- che dữ liệu

    /**
     * Che các trường nhạy cảm trước khi serialize (FR-3).
     *
     * <p>Che theo <b>tên khoá</b> chứ không theo giá trị: không thể nhận ra một
     * mật khẩu bằng nội dung của nó, nhưng luôn biết cột nào chứa nó.
     */
    public static Map<String, Object> maskForLog(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (key == null) {
                return;
            }
            String lower = key.toLowerCase(Locale.ROOT);
            boolean forbidden = FORBIDDEN_KEY_PARTS.stream().anyMatch(lower::contains);
            out.put(key, forbidden ? MASKED : value);
        });
        return out;
    }

    // ---------------------------------------------------------------- ngữ cảnh request

    private static HttpServletRequest currentRequest() {
        try {
            var attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes servletAttrs) {
                return servletAttrs.getRequest();
            }
        } catch (Exception ignored) {
            // Ngoài request (job nền) — không có gì để lấy.
        }
        return null;
    }

    /** IP người gọi, đọc header proxy trước để sau reverse proxy vẫn đúng. */
    static String currentIp() {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return null;
        }
        for (String header : new String[]{"X-Forwarded-For", "X-Real-IP"}) {
            String value = request.getHeader(header);
            if (value != null && !value.isBlank()) {
                int comma = value.indexOf(',');
                return (comma > 0 ? value.substring(0, comma) : value).trim();
            }
        }
        return request.getRemoteAddr();
    }

    static String currentUserAgent() {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return null;
        }
        String ua = request.getHeader("User-Agent");
        if (ua == null) {
            return null;
        }
        return ua.length() > 255 ? ua.substring(0, 255) : ua;
    }

    private String serialize(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (Exception e) {
            log.warn("Không serialize được metadata nhật ký: {}", e.getMessage());
            return null;
        }
    }
}
