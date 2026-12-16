package com.autocut.audit;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * AC-5: chỉ ADMIN đọc được nhật ký toàn hệ thống.
 * FR-6: lọc + phân trang; size bị chặn ở 100.
 */
class AuditControllerTest {

    private AuditLogRepository repository;
    private AuditController controller;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(AuditLogRepository.class);
        controller = new AuditController(repository);
    }

    private static com.autocut.auth.AuthPrincipal principal(String role) {
        return new com.autocut.auth.AuthPrincipal(1L, "u@x.vn", role, false, "jti");
    }

    @Test
    @DisplayName("AC-5: người không phải ADMIN nhận 403 FORBIDDEN_ACTION")
    void nonAdmin_gets403() {
        ResponseEntity<?> res = controller.list(
                principal("INSTRUCTOR"), null, null, null, null, null, 0, 20);

        Assertions.assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) res.getBody();
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("error");
        Assertions.assertEquals("FORBIDDEN_ACTION", error.get("code"));
    }

    @Test
    @DisplayName("ADMIN đọc được; size > 100 bị kẹp về 100")
    void admin_canListAndSizeIsCapped() {
        Mockito.when(repository.search(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(),
                        Mockito.any(), Mockito.any()))
                .thenReturn(List.of());

        ResponseEntity<?> res = controller.list(
                principal("ADMIN"), null, null, null, null, null, 0, 5000);

        Assertions.assertEquals(HttpStatus.OK, res.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) res.getBody();
        Assertions.assertEquals(100, body.get("size"), "size phải bị chặn ở 100");
    }

    @Test
    @DisplayName("FR-6: truyền đủ bộ lọc xuống repository")
    void admin_listPassesFilters() {
        Mockito.when(repository.search(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(),
                        Mockito.any(), Mockito.any()))
                .thenReturn(List.of());

        controller.list(principal("ADMIN"), 3L, "VIDEO_DELETED", "VIDEO", "42",
                "2026-01-01T00:00:00Z", 0, 20);

        Mockito.verify(repository).search(
                Mockito.eq(3L),
                Mockito.eq(AuditAction.VIDEO_DELETED),
                Mockito.eq("VIDEO"),
                Mockito.eq("42"),
                Mockito.eq(Instant.parse("2026-01-01T00:00:00Z")),
                Mockito.any(org.springframework.data.domain.Pageable.class));
    }

    @Test
    @DisplayName("Trả đúng JSON contract: items + page + size + total")
    void responseShape() {
        AuditLogEntity e = new AuditLogEntity();
        e.setId(981L);
        e.setOccurredAt(Instant.parse("2026-11-16T09:12:44Z"));
        e.setActorUserId(3L);
        e.setActorEmail("gv@x.vn");
        e.setAction(AuditAction.VIDEO_DELETED);
        e.setTargetType("VIDEO");
        e.setTargetId("42");
        e.setOutcome("SUCCESS");
        e.setIp("203.0.113.5");
        e.setMetadataJson("{\"fileName\":\"bai5_oop.mp4\"}");

        Mockito.when(repository.search(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(),
                        Mockito.any(), Mockito.any()))
                .thenReturn(List.of(e));

        ResponseEntity<?> res = controller.list(principal("ADMIN"), null, null, null, null, null, 0, 20);

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) res.getBody();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) body.get("items");

        Assertions.assertEquals(1, items.size());
        Map<String, Object> item = items.get(0);
        Assertions.assertEquals(981L, item.get("id"));
        Assertions.assertEquals("VIDEO_DELETED", item.get("action"));
        Assertions.assertEquals(0, body.get("page"));
        Assertions.assertEquals(20, body.get("size"));
        Assertions.assertEquals(1, body.get("total"));

        @SuppressWarnings("unchecked")
        Map<String, Object> actor = (Map<String, Object>) item.get("actor");
        Assertions.assertEquals(3L, actor.get("id"));
        Assertions.assertEquals("gv@x.vn", actor.get("email"));

        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) item.get("target");
        Assertions.assertEquals("VIDEO", target.get("type"));
        Assertions.assertEquals("42", target.get("id"));
    }
}
