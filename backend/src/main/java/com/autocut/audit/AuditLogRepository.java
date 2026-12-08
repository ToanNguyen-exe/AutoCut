package com.autocut.audit;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

/**
 * Truy vấn nhật ký (F08 FR-6).
 *
 * <p>Cố ý <b>không</b> khai báo {@code save}/{@code delete} ở đây: chỉ
 * {@link AuditWriter} được ghi, và ghi thì phải qua entity factory. Nhờ vậy một
 * controller không thể vô tình sửa bản ghi đã có.
 */
public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long> {

    /**
     * Tìm nhật ký theo bộ lọc tuỳ chọn. Mọi tham số null đều bị bỏ qua.
     *
     * <p>Dùng {@code CAST(:x AS ...)} cho tham số thời gian vì Hibernate cần kiểu
     * rõ ràng khi tham số có thể null và DB là Postgres.
     */
    @Query("""
            SELECT a FROM AuditLogEntity a
            WHERE (:actorUserId IS NULL OR a.actorUserId = :actorUserId)
              AND (:action IS NULL OR a.action = :action)
              AND (:targetType IS NULL OR a.targetType = :targetType)
              AND (:targetId IS NULL OR a.targetId = :targetId)
              AND (:since IS NULL OR a.occurredAt >= :since)
            ORDER BY a.occurredAt DESC, a.id DESC
            """)
    List<AuditLogEntity> search(@Param("actorUserId") Long actorUserId,
                                @Param("action") AuditAction action,
                                @Param("targetType") String targetType,
                                @Param("targetId") String targetId,
                                @Param("since") Instant since,
                                Pageable pageable);

    /** AC-6: xoá bản ghi cũ hơn cutoff. Trả về số dòng đã xoá. */
    long deleteByOccurredAtBefore(Instant cutoff);
}
