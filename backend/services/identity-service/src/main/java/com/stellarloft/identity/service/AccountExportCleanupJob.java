package com.stellarloft.identity.service;

import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.map.AccountExportMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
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

    @Scheduled(cron = "0 40 3 * * *", zone = "Asia/Shanghai")
    public void cleanup() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(properties.getRetentionDays());
        List<AccountExport> expired = exportMapper.selectExpiredCompleted(cutoff, BATCH);
        int deleted = 0;
        for (AccountExport row : expired) {
            archiveStore.delete(row.getId());
            deleteFile(row.getFilePath());
            exportMapper.deleteById(row.getId());
            deleted++;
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
