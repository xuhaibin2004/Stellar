package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.converter.AccountExportConverter;
import com.stellarloft.identity.service.AccountExportDownload;
import com.stellarloft.identity.service.AccountExportProcessor;
import com.stellarloft.identity.service.ExportArchiveStore;
import com.stellarloft.identity.vo.AccountExportRequestResponse;
import com.stellarloft.identity.vo.AccountExportStatusResponse;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.map.AccountExportMapper;
import com.stellarloft.identity.service.AccountExportService;
import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** 导出任务编排。最新一条任务代表当前用户可查看的状态。 */
@Slf4j
@Service
public class AccountExportServiceImpl implements AccountExportService {

    private final AccountExportMapper exportMapper;
    private final AccountExportProcessor processor;
    private final ExportArchiveStore archiveStore;
    private final AccountExportProperties properties;
    private final UserMapper userMapper;
    private final Executor executor;
    private final TransactionTemplate transaction;

    public AccountExportServiceImpl(AccountExportMapper exportMapper, AccountExportProcessor processor,
                                    ExportArchiveStore archiveStore, AccountExportProperties properties,
                                    UserMapper userMapper, @Qualifier("accountExportExecutor") Executor executor,
                                    PlatformTransactionManager transactionManager) {
        this.exportMapper = exportMapper;
        this.processor = processor;
        this.archiveStore = archiveStore;
        this.properties = properties;
        this.userMapper = userMapper;
        this.executor = executor;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public AccountExportRequestResponse request(Long userId) {
        AccountExport row = transaction.execute(status -> createPendingExport(userId));
        try {
            executor.execute(() -> processor.process(row.getId(), userId));
        } catch (RejectedExecutionException e) {
            transaction.executeWithoutResult(status -> exportMapper.markRejected(row.getId(), LocalDateTime.now()));
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "导出服务繁忙，请稍后重试");
        }
        log.info("账号导出发起: exportId={}, userId={}", row.getId(), userId);
        return AccountExportConverter.toRequest(row);
    }

    private AccountExport createPendingExport(Long userId) {
        User user = userMapper.selectByIdForUpdate(userId);
        if (user == null || !User.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        cleanupExpired(userId);
        Long openCount = exportMapper.selectCount(new LambdaQueryWrapper<AccountExport>()
                .eq(AccountExport::getUserId, userId)
                .and(w -> w.eq(AccountExport::getStatus, ExportStatus.PENDING)
                        .or().eq(AccountExport::getStatus, ExportStatus.RUNNING)));
        if (openCount > 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "已有导出任务进行中");
        }

        AccountExport row = new AccountExport();
        row.setUserId(userId);
        row.setStatus(ExportStatus.PENDING);
        row.setCreatedAt(LocalDateTime.now());
        exportMapper.insert(row);
        return row;
    }

    @Override
    public AccountExportStatusResponse status(Long userId) {
        AccountExport row = latest(userId);
        return AccountExportConverter.toStatus(row);
    }

    @Override
    public AccountExportDownload download(Long userId) {
        AccountExport row = latest(userId);
        if (row == null || !isDownloadable(row)) {
            throw new BizException(ErrorCode.NOT_FOUND, "导出文件不存在或已过期");
        }
        byte[] archived = archiveStore.find(row.getId());
        if (archived != null) {
            return new AccountExportDownload(new ByteArrayResource(archived),
                    "stellarloft-export-" + row.getId() + ".zip", archived.length);
        }
        Path file = resolveFile(row, userId);
        try {
            long size = Files.size(file);
            return new AccountExportDownload(new FileSystemResource(file),
                    "stellarloft-export-" + row.getId() + ".zip", size);
        } catch (Exception e) {
            throw new BizException(ErrorCode.NOT_FOUND, "导出文件不存在或已过期");
        }
    }

    private AccountExport latest(Long userId) {
        List<AccountExport> rows = exportMapper.selectList(new LambdaQueryWrapper<AccountExport>()
                .eq(AccountExport::getUserId, userId)
                .orderByDesc(AccountExport::getCreatedAt)
                .orderByDesc(AccountExport::getId)
                .last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private boolean isDownloadable(AccountExport row) {
        return ExportStatus.COMPLETED.equals(row.getStatus())
                && row.getCreatedAt() != null
                && row.getCreatedAt().plusDays(properties.getRetentionDays()).isAfter(LocalDateTime.now());
    }

    private void cleanupExpired(Long userId) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(properties.getRetentionDays());
        List<AccountExport> expired = exportMapper.selectList(new LambdaQueryWrapper<AccountExport>()
                .eq(AccountExport::getUserId, userId)
                .eq(AccountExport::getStatus, ExportStatus.COMPLETED)
                .lt(AccountExport::getCreatedAt, cutoff));
        for (AccountExport row : expired) {
            archiveStore.delete(row.getId());
            deleteQuietly(resolveFile(row, userId));
            exportMapper.deleteById(row.getId());
        }
    }

    private Path resolveFile(AccountExport row, Long userId) {
        Path root = Paths.get(properties.getExportDir()).normalize();
        if (row.getFilePath() == null || row.getFilePath().isBlank()) {
            return root.resolve(String.valueOf(userId)).resolve(row.getId() + ".zip");
        }
        Path path = root.resolve(row.getFilePath()).normalize();
        if (!path.startsWith(root)) {
            throw new BizException(ErrorCode.NOT_FOUND, "导出文件不存在或已过期");
        }
        return path;
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (Exception ignored) {
            // 清理失败不阻塞发起；下一轮清理仍可重试
        }
    }
}
