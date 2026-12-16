package com.autocut.audit;

import java.time.Instant;

/**
 * Một sự kiện nhật ký đã "chụp" xong actor/IP/UA (F08 FR-5 bước 1).
 *
 * <p>Bất biến là cố ý: sau khi rời khỏi luồng request, {@code SecurityContext} và
 * {@code RequestContextHolder} trả về null nên mọi thứ phải được đọc sẵn ở đây.
 */
public record AuditEvent(
        Instant occurredAt,
        Long actorUserId,
        String actorEmail,
        AuditAction action,
        String targetType,
        String targetId,
        String outcome,
        String ip,
        String userAgent,
        String metadataJson
) {
}
