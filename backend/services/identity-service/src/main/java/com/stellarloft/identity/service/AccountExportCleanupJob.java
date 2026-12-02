package com.stellarloft.identity.service;

import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.map.AccountExportMapper;
import com.stellarloft.common.redis.LeaseLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;

/** 每日清理过期导出任务与归档 BLOB。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountExportCleanupJob {

    private static final int BATCH = 200;

    private final AccountExportMapper exportMapper;
    private final ExportArchiveStore archiveStore;
    private final AccountExportProperties properties;
    private final LeaseLock<?> leaseLock;

    @Scheduled(cron = "0 40 3 * * *", zone = "Asia/Shanghai")
    public void cleanup() {
        var acquired = leaseLock.tryAcquire("stellar:identity:export-cleanup:lock", Duration.ofMinutes(5));
        if (acquired.isEmpty()) {
            return;
        }
        try (var lease = acquired.get()) {
            drain(lease);
        }
    }

    private void drain(LeaseLock.Lease lease) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(properties.getRetentionDays());
        int deleted = 0;
        int maxBatches = Math.max(1, properties.getCleanupMaxBatches());
        for (int batch = 0; batch < maxBatches; batch++) {
            List<AccountExport> expired = exportMapper.selectExpiredCompleted(cutoff, BATCH);
            for (AccountExport row : expired) {
                archiveStore.delete(row.getId());
                deleteFile(row.getFilePath());
                exportMapper.deleteById(row.getId());
                deleted++;
            }
            if (expired.size() < BATCH || (batch + 1 < maxBatches && !lease.renew())) {
                break;
            }
        }
        if (deleted > 0) {
            log.info("过期账号导出清理: deleted={}", deleted);
        }
    }

    private void deleteFile(String filePath) {
        if (!StringUtils.hasText(filePath)) {
            return;
        }
        try {
            Path root = Paths.get(properties.getExportDir()).normalize();
            Path path = root.resolve(filePath).normalize();
            if (path.startsWith(root)) {
                Files.deleteIfExists(path);
            }
        } catch (Exception ignored) {
            // 文件清理失败不阻断归档/任务行删除
        }
    }
}
