package com.autocut.audit;

import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.RolePermissionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * API đọc nhật ký cho admin (F08 AC-5, FR-6).
 *
 * <p>Kiểm quyền làm ngay trong method chứ không dựa vào cấu hình
 * {@code SecurityConfig}: chỉ một endpoint, và trả lỗi đúng định dạng AD-5 để
 * frontend admin xử lý giống mọi endpoint khác.
 */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
public class AuditController {

    /** Chặn trên của {@code size}; vượt thì kẹp về đây thay vì trả lỗi. */
    static final int MAX_PAGE_SIZE = 100;

    static final int DEFAULT_PAGE_SIZE = 20;

    private final AuditLogRepository repository;
    private RolePermissionService rolePermissionService;

    public AuditController(AuditLogRepository repository) {
        this.repository = repository;
    }

    @Autowired(required = false)
    public void setRolePermissionService(RolePermissionService rolePermissionService) {
        this.rolePermissionService = rolePermissionService;
    }

    @GetMapping
    public ResponseEntity<?> list(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(required = false) Long actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String targetId,
            @RequestParam(required = false) String since,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        boolean allowed = rolePermissionService != null
                ? rolePermissionService.canManageUsersRoles(principal)
                : (principal != null && "ADMIN".equalsIgnoreCase(principal.role()));
        if (!allowed) {
            return forbidden();
        }

        int safePage = Math.max(0, page);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);

        AuditAction parsedAction = parseAction(action);
        Instant parsedSince = parseInstant(since);

        List<AuditLogEntity> rows = repository.search(
                actorId,
                parsedAction,
                blankToNull(targetType),
                blankToNull(targetId),
                parsedSince,
                PageRequest.of(safePage, safeSize));

        List<Map<String, Object>> items = rows.stream().map(AuditController::toItem).toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("page", safePage);
        body.put("size", safeSize);
        body.put("total", items.size());
        return ResponseEntity.ok(body);
    }

    private static ResponseEntity<?> forbidden() {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", "FORBIDDEN_ACTION");
        error.put("message", "Chỉ quản trị viên mới xem được nhật ký hệ thống.");
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", error));
    }

    /** Action lạ thì coi như không lọc, thay vì trả 500 từ tầng JPA. */
    private static AuditAction parseAction(String raw) {
        String value = blankToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return AuditAction.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant parseInstant(String raw) {
        String value = blankToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String blankToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Map<String, Object> toItem(AuditLogEntity e) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", e.getId());
        item.put("occurredAt", e.getOccurredAt() == null ? null : e.getOccurredAt().toString());
        item.put("action", e.getAction() == null ? null : e.getAction().name());
        item.put("outcome", e.getOutcome());

        Map<String, Object> actor = new LinkedHashMap<>();
        actor.put("id", e.getActorUserId());
        actor.put("email", e.getActorEmail());
        item.put("actor", actor);

        Map<String, Object> target = new LinkedHashMap<>();
        target.put("type", e.getTargetType());
        target.put("id", e.getTargetId());
        item.put("target", target);

        item.put("ip", e.getIp());
        item.put("userAgent", e.getUserAgent());
        item.put("metadata", e.getMetadataJson());
        return item;
    }
}
