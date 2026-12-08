package com.autocut.audit;

import com.autocut.auth.AuthPrincipal;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * F08 FR-5: ghi nhật ký không được làm hỏng thao tác chính, và actor phải được
 * lấy đúng ngay cả khi ghi chạy ở luồng khác.
 */
class AuditServiceTest {

    /** Writer giả: ghi lại sự kiện, có thể cấu hình để ném lỗi. */
    private static final class RecordingWriter extends AuditWriter {
        final java.util.List<AuditEvent> events = new java.util.ArrayList<>();
        boolean explode = false;

        RecordingWriter() {
            super(null);
        }

        @Override
        public void write(AuditEvent event) {
            if (explode) {
                throw new IllegalStateException("DB sập (giả lập)");
            }
            events.add(event);
        }
    }

    private static AuthPrincipal principal() {
        return new AuthPrincipal(7L, "gv@x.vn", "INSTRUCTOR", false, "jti-7");
    }

    @Test
    @DisplayName("record() chụp actor và metadata đã che ngay tại luồng gọi")
    void record_capturesActorOnCallingThread() {
        RecordingWriter writer = new RecordingWriter();
        AuditService service = new AuditService(writer);

        service.record(principal(), AuditAction.VIDEO_ACCESS_GRANTED, "VIDEO", "42",
                Map.of("granteeId", 9, "password", "bi-mat"));

        Assertions.assertEquals(1, writer.events.size());
        AuditEvent event = writer.events.get(0);
        Assertions.assertEquals(7L, event.actorUserId());
        Assertions.assertEquals("gv@x.vn", event.actorEmail());
        Assertions.assertEquals(AuditAction.VIDEO_ACCESS_GRANTED, event.action());
        Assertions.assertEquals("VIDEO", event.targetType());
        Assertions.assertEquals("42", event.targetId());
        Assertions.assertEquals("SUCCESS", event.outcome());
        Assertions.assertEquals(AuditService.MASKED, event.metadataJson().contains("bi-mat")
                ? "KHONG_DUOC_PHEP" : AuditService.MASKED,
                "Mật khẩu không được lọt vào metadata");
    }

    @Test
    @DisplayName("FR-5: writer ném lỗi thì record() không ném ra ngoài")
    void record_failure_doesNotPropagate() {
        RecordingWriter writer = new RecordingWriter();
        writer.explode = true;
        AuditService service = new AuditService(writer);

        Assertions.assertDoesNotThrow(() ->
                service.record(principal(), AuditAction.PROJECT_SAVED, "VIDEO", "1", Map.of()),
                "Ghi nhật ký lỗi không được làm hỏng thao tác chính");
    }

    @Test
    @DisplayName("FR-5: sự kiện ngoài request dùng Actor.system() -> actor null, email 'system'")
    void record_withExplicitSystemActor() {
        RecordingWriter writer = new RecordingWriter();
        AuditService service = new AuditService(writer);

        service.record(AuditService.Actor.system(), AuditAction.VIDEO_DELETED, "VIDEO", "5", Map.of());

        AuditEvent event = writer.events.get(0);
        Assertions.assertNull(event.actorUserId());
        Assertions.assertEquals("system", event.actorEmail());
    }

    @Test
    @DisplayName("FR-5: sự kiện nền dùng Actor.of(userId) -> actor không null")
    void record_withExplicitUserActor() {
        RecordingWriter writer = new RecordingWriter();
        AuditService service = new AuditService(writer);

        service.record(AuditService.Actor.of(11L, "a@b.vn"), AuditAction.CUT_JOB_FINISHED, "JOB", "j-1", Map.of());

        AuditEvent event = writer.events.get(0);
        Assertions.assertEquals(11L, event.actorUserId());
        Assertions.assertEquals("a@b.vn", event.actorEmail());
    }

    @Test
    @DisplayName("AC-2: đăng nhập thất bại ghi actor_user_id NULL nhưng giữ email đã thử")
    void record_loginFailed_keepsEmailWithoutUserId() {
        RecordingWriter writer = new RecordingWriter();
        AuditService service = new AuditService(writer);

        service.recordFailure(AuditService.Actor.anonymous("x@y.vn"), AuditAction.AUTH_LOGIN_FAILED,
                "USER", null, Map.of("reason", "BAD_CREDENTIALS"));

        AuditEvent event = writer.events.get(0);
        Assertions.assertNull(event.actorUserId(), "Đăng nhập thất bại không có user id");
        Assertions.assertEquals("x@y.vn", event.actorEmail());
        Assertions.assertEquals("FAILURE", event.outcome());
    }

    @Test
    @DisplayName("Không set outcome thì mặc định SUCCESS")
    void record_defaultsToSuccess() {
        RecordingWriter writer = new RecordingWriter();
        AuditService service = new AuditService(writer);

        service.record(principal(), AuditAction.PROJECT_SAVED, "VIDEO", "1", Map.of());

        Assertions.assertEquals("SUCCESS", writer.events.get(0).outcome());
    }

    @Test
    @DisplayName("Danh sách action theo FR-1 không thiếu mục nào")
    void auditAction_coversFr1() {
        List<String> required = List.of(
                "AUTH_LOGIN_SUCCESS", "AUTH_LOGIN_FAILED", "AUTH_LOGOUT",
                "AUTH_PASSWORD_CHANGED", "AUTH_TOKEN_REUSE_DETECTED",
                "USER_CREATED", "USER_ROLE_CHANGED", "USER_DISABLED",
                "VIDEO_UPLOADED", "VIDEO_ANALYZED", "VIDEO_ACCESS_GRANTED",
                "VIDEO_ACCESS_REVOKED", "VIDEO_TRASHED", "VIDEO_RESTORED", "VIDEO_DELETED",
                "SEGMENTS_SAVED", "PROJECT_SAVED",
                "CUT_JOB_STARTED", "CUT_JOB_FINISHED", "CLIP_DOWNLOADED",
                "ZIP_DOWNLOADED", "CONCAT_CREATED",
                "AI_KEY_UPDATED", "AI_KEY_DELETED");

        List<String> actual = java.util.Arrays.stream(AuditAction.values()).map(Enum::name).toList();
        for (String req : required) {
            Assertions.assertTrue(actual.contains(req), "Thiếu action FR-1: " + req);
        }
    }
}
