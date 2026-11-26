package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.map.AccountExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 注销参与者（order=10）：中止在途导出、清理导出文件与导出表行。
 */
@Component
@RequiredArgsConstructor
public class AccountExportCleanupParticipant implements UserDeletionParticipant {

    private final AccountExportMapper exportMapper;
    private final ExportArchiveStore archiveStore;
    private final AccountExportProperties properties;

    @Override
    public int order() {
        return 10;
    }

    @Override
    public String name() {
        return "account-export-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        List<AccountExport> openRows = exportMapper.selectList(new LambdaQueryWrapper<AccountExport>()
                .eq(AccountExport::getUserId, userId)
                .and(w -> w.eq(AccountExport::getStatus, ExportStatus.PENDING)
                        .or().eq(AccountExport::getStatus, ExportStatus.RUNNING)));
        LocalDateTime now = LocalDateTime.now();
        for (AccountExport row : openRows) {
            if (ExportStatus.PENDING.equals(row.getStatus())) {
                exportMapper.markRunning(row.getId());
            }
            exportMapper.markFailed(row.getId(), "ACCOUNT_DELETED", now);
        }
        List<AccountExport> allRows = exportMapper.selectList(new LambdaQueryWrapper<AccountExport>()
                .eq(AccountExport::getUserId, userId));
        List<Path> files = new ArrayList<>();
        for (AccountExport row : allRows) {
            archiveStore.delete(row.getId());
            Path file = exportFile(row);
            if (file != null) {
                files.add(file);
            }
        }
        archiveStore.deleteByUser(userId);
        exportMapper.delete(new LambdaQueryWrapper<AccountExport>()
                .eq(AccountExport::getUserId, userId));
        deleteAfterCommit(files);
    }

    private Path exportFile(AccountExport row) {
        if (!StringUtils.hasText(row.getFilePath())) {
            return null;
        }
        try {
            Path root = Paths.get(properties.getExportDir()).normalize();
            Path path = root.resolve(row.getFilePath()).normalize();
            return path.startsWith(root) ? path : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void deleteAfterCommit(List<Path> files) {
        Runnable cleanup = () -> files.forEach(path -> {
            try {
                Files.deleteIfExists(path);
            } catch (Exception ignored) {
                // 文件清理失败不影响已提交的注销
            }
        });
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanup.run();
                }
            });
        } else {
            cleanup.run();
        }
    }
}
