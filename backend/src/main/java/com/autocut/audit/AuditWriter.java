package com.autocut.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi một {@link AuditEvent} xuống DB (F08 FR-5).
 *
 * <p><b>Vì sao {@code REQUIRES_NEW}:</b> nhật ký phải sống sót kể cả khi thao tác
 * chính bị rollback — đó chính là lúc cần ghi nhất ("ai đã cố xoá video này").
 * Nếu dùng chung transaction, lỗi ở thao tác chính sẽ cuốn luôn dòng nhật ký đi.
 *
 * <p><b>Vì sao nuốt mọi lỗi:</b> ghi nhật ký hỏng (DB đầy, mất kết nối) không
 * được phép làm hỏng thao tác của người dùng. Lỗi được log ở mức ERROR để còn
 * phát hiện qua giám sát.
 *
 * <p>Lớp này tách khỏi {@link AuditService} để test service không cần Spring, và
 * để không ai lỡ tay gọi thẳng từ controller.
 */
@Component
public class AuditWriter {

    private static final Logger log = LoggerFactory.getLogger(AuditWriter.class);

    private final AuditLogRepository repository;

    public AuditWriter(AuditLogRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(AuditEvent event) {
        try {
            repository.save(AuditLogEntity.fromEvent(event));
        } catch (Exception e) {
            log.error("Không ghi được nhật ký action={} actor={} target={}:{} — {}",
                    event.action(), event.actorUserId(),
                    event.targetType(), event.targetId(), e.getMessage(), e);
        }
    }
}
