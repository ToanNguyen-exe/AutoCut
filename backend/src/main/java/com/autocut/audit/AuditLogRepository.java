package com.autocut.audit;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Truy vấn nhật ký (F08 FR-6).
 *
 * <p>Cố ý <b>không</b> khai báo {@code save}/{@code delete} ở đây: chỉ
 * {@link AuditWriter} được ghi, và ghi thì phải qua entity factory. Nhờ vậy một
 * controller không thể vô tình sửa bản ghi đã có.
 *
 * <p><b>Vì sao dùng {@link Specification} thay cho JPQL {@code :param IS NULL}:</b>
 * cách viết {@code WHERE (:actorUserId IS NULL OR a.actorUserId = :actorUserId)}
 * chạy được trên H2 nhưng PostgreSQL không suy được kiểu của tham số khi nó null
 * ("could not determine data type of parameter $N"), làm endpoint admin trả 500.
 * Dựng điều kiện theo từng tham số non-null thì câu SQL sinh ra không còn tham
 * số null nào để đoán kiểu.
 */
public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long>,
        JpaSpecificationExecutor<AuditLogEntity> {

    /**
     * Tìm nhật ký theo bộ lọc tuỳ chọn. Mọi tham số null đều bị bỏ qua.
     *
     * <p>Giữ nguyên chữ ký cũ để không phải sửa nơi gọi và mock trong test.
     */
    default List<AuditLogEntity> search(Long actorUserId,
                                        AuditAction action,
                                        String targetType,
                                        String targetId,
                                        Instant since,
                                        Pageable pageable) {
        return findAll(buildSpec(actorUserId, action, targetType, targetId, since), pageable)
                .getContent();
    }

    private Specification<AuditLogEntity> buildSpec(Long actorUserId,
                                                    AuditAction action,
                                                    String targetType,
                                                    String targetId,
                                                    Instant since) {
        return (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> predicates = new ArrayList<>();
            if (actorUserId != null) {
                predicates.add(cb.equal(root.get("actorUserId"), actorUserId));
            }
            if (action != null) {
                predicates.add(cb.equal(root.get("action"), action));
            }
            if (targetType != null) {
                predicates.add(cb.equal(root.get("targetType"), targetType));
            }
            if (targetId != null) {
                predicates.add(cb.equal(root.get("targetId"), targetId));
            }
            if (since != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), since));
            }
            if (predicates.isEmpty()) {
                return cb.conjunction();
            }
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
    }

    /** AC-6: xoá bản ghi cũ hơn cutoff. Trả về số dòng đã xoá. */
    long deleteByOccurredAtBefore(Instant cutoff);
}
