package com.stellarloft.content.service;

import com.stellarloft.content.map.ContentQuotaMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/** 每日配额只服务当天；保留 7 天便于排障，之后删除。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentQuotaCleanupJob {

    private static final int RETENTION_DAYS = 7;

    private final ContentQuotaMapper quotaMapper;

    @Scheduled(cron = "${stellar.content.quota-cleanup-cron:0 30 3 * * *}")
    public void cleanup() {
        int deleted = quotaMapper.deleteBefore(LocalDate.now().minusDays(RETENTION_DAYS));
        if (deleted > 0) {
            log.info("每日创作配额清理: deleted={}", deleted);
        }
    }
}
