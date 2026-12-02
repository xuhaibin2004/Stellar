package com.stellarloft.content.service;

import com.stellarloft.content.map.ContentQuotaMapper;
import com.stellarloft.common.redis.LeaseLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.Duration;

/** 每日配额只服务当天；保留 7 天便于排障，之后删除。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentQuotaCleanupJob {

    private static final int RETENTION_DAYS = 7;
    private static final int BATCH_SIZE = 500;
    private static final int MAX_BATCHES = 20;

    private final ContentQuotaMapper quotaMapper;
    private final LeaseLock<?> leaseLock;

    @Scheduled(cron = "${stellar.content.quota-cleanup-cron:0 30 3 * * *}")
    public void cleanup() {
        var acquired = leaseLock.tryAcquire("stellar:content:quota-cleanup:lock", Duration.ofMinutes(5));
        if (acquired.isEmpty()) {
            return;
        }
        try (var lease = acquired.get()) {
            drain(lease);
        }
    }

    private void drain(LeaseLock.Lease lease) {
        LocalDate cutoff = LocalDate.now(ContentQuotaService.QUOTA_ZONE).minusDays(RETENTION_DAYS);
        int deleted = 0;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            int batchDeleted = quotaMapper.deleteBefore(cutoff, BATCH_SIZE);
            deleted += batchDeleted;
            if (batchDeleted < BATCH_SIZE || (batch + 1 < MAX_BATCHES && !lease.renew())) {
                break;
            }
        }
        if (deleted > 0) {
            log.info("每日创作配额清理: deleted={}", deleted);
        }
    }
}
