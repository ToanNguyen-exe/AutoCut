package com.autocut.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Dọn nhật ký cũ (F08 AC-6).
 *
 * <p>Nhật ký append-only nên bảng chỉ lớn dần; job này là đường duy nhất xoá được.
 * Lỗi không được ném ra ngoài vì sẽ huỷ luôn các lần chạy sau của scheduler.
 */
@Component
public class AuditRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(AuditRetentionJob.class);

    private final AuditLogRepository repository;
    private final long retentionDays;
    private final Clock clock;

    public AuditRetentionJob(AuditLogRepository repository,
                             @Value("${autocut.audit.retention-days:365}") long retentionDays,
                             Clock clock) {
        this.repository = repository;
        this.retentionDays = retentionDays;
        this.clock = clock;
    }

    /** Chạy 03:00 mỗi ngày — ngoài giờ làm việc, tránh tranh I/O với người dùng. */
    @Scheduled(cron = "${autocut.audit.retention-cron:0 0 3 * * *}")
    public void purgeExpired() {
        try {
            Instant cutoff = clock.instant().minus(Duration.ofDays(retentionDays));
            long deleted = repository.deleteByOccurredAtBefore(cutoff);
            if (deleted > 0) {
                log.info("Dọn nhật ký: xoá {} bản ghi cũ hơn {} ngày (trước {})",
                        deleted, retentionDays, cutoff);
            }
        } catch (Exception e) {
            log.error("Không dọn được nhật ký cũ: {}", e.getMessage(), e);
        }
    }
}
