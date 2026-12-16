package com.autocut.audit;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

/**
 * AC-6: job don xoa ban ghi cu hon so ngay cau hinh, giu ban ghi con han.
 */
class AuditRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-12-07T03:00:00Z");

    @Test
    @DisplayName("AC-6: cutoff = now - retentionDays, goi repository dung mot lan")
    void deletesOnlyExpiredRecords() {
        AuditLogRepository repo = Mockito.mock(AuditLogRepository.class);
        Mockito.when(repo.deleteByOccurredAtBefore(Mockito.any())).thenReturn(1L);

        new AuditRetentionJob(repo, 365, Clock.fixed(NOW, ZoneOffset.UTC)).purgeExpired();

        Mockito.verify(repo).deleteByOccurredAtBefore(NOW.minus(Duration.ofDays(365)));
        Mockito.verifyNoMoreInteractions(repo);
    }

    @Test
    @DisplayName("Retention lay tu cau hinh, khong hard-code 365")
    void retentionDaysIsConfigurable() {
        AuditLogRepository repo = Mockito.mock(AuditLogRepository.class);
        Mockito.when(repo.deleteByOccurredAtBefore(Mockito.any())).thenReturn(0L);

        new AuditRetentionJob(repo, 30, Clock.fixed(NOW, ZoneOffset.UTC)).purgeExpired();

        Mockito.verify(repo).deleteByOccurredAtBefore(NOW.minus(Duration.ofDays(30)));
    }

    @Test
    @DisplayName("Job loi khong duoc nem ra ngoai scheduler")
    void purgeFailureDoesNotThrow() {
        AuditLogRepository repo = Mockito.mock(AuditLogRepository.class);
        Mockito.when(repo.deleteByOccurredAtBefore(Mockito.any()))
                .thenThrow(new RuntimeException("DB tam thoi khong truy cap duoc"));

        AuditRetentionJob job = new AuditRetentionJob(repo, 365, Clock.fixed(NOW, ZoneOffset.UTC));

        Assertions.assertDoesNotThrow(job::purgeExpired);
    }
}
