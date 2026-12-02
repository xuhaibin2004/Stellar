package com.stellarloft.identity.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.identity.api.AccountExportPartition;
import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.map.AccountExportMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 导出打包器：从本地/远端数据源聚合全部 10 个分区，写入 ZIP 后落 MySQL 归档。
 *
 * <p>归档以 {@code t_account_export_archive} 为唯一产物，{@code file_path} 置空；
 * 临时文件只在本实例存在，写完立即删除。
 */
@Slf4j
@Component
public class AccountExportProcessor {

    private static final Set<String> EXPECTED_PARTITIONS = Set.of(
            "profile", "posts", "questions", "answers", "comments", "votes",
            "engagement", "messages", "notifications", "reputation");

    private final AccountExportMapper exportMapper;
    private final ObjectMapper objectMapper;
    private final AccountExportProperties properties;
    private final ExportArchiveStore archiveStore;
    private final List<AccountExportSource> sources;
    private final TransactionTemplate transaction;

    public AccountExportProcessor(
            AccountExportMapper exportMapper,
            ObjectMapper objectMapper,
            AccountExportProperties properties,
            ExportArchiveStore archiveStore,
            List<AccountExportSource> sources,
            PlatformTransactionManager transactionManager) {
        this.exportMapper = exportMapper;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.archiveStore = archiveStore;
        this.sources = sources == null ? List.of() : sources;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        if (this.sources.isEmpty()) {
            throw new IllegalStateException("导出数据源不能为空");
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void process(Long exportId, Long userId) {
        if (!Boolean.TRUE.equals(transaction.execute(status -> exportMapper.markRunning(exportId) == 1))) {
            return;
        }
        Path temp = null;
        try {
            Path root = Paths.get(properties.getExportDir()).normalize();
            temp = root.resolve(String.valueOf(userId)).resolve(exportId + ".zip.tmp").normalize();
            Files.createDirectories(temp.getParent());
            List<AccountExportPartition> partitions = loadPartitions(userId);
            writeZip(partitions, temp);
            long size = Files.size(temp);
            if (size > properties.getMaxBytes()) {
                throw new IllegalStateException("导出文件超过上限 " + properties.getMaxBytes() + " 字节");
            }
            byte[] content = Files.readAllBytes(temp);
            boolean completed = Boolean.TRUE.equals(transaction.execute(status -> {
                if (exportMapper.markCompleted(exportId, null, size, LocalDateTime.now()) == 0) {
                    return false;
                }
                archiveStore.save(exportId, userId, content);
                return true;
            }));
            if (completed) {
                log.info("账号导出完成: exportId={}, userId={}, status={}, size={}",
                        exportId, userId, ExportStatus.COMPLETED, size);
            }
        } catch (Exception e) {
            transaction.executeWithoutResult(status -> exportMapper.markFailed(exportId, sanitize(e), LocalDateTime.now()));
            log.warn("账号导出失败: exportId={}, userId={}, status={}",
                    exportId, userId, ExportStatus.FAILED);
        } finally {
            deleteQuietly(temp);
        }
    }

    private List<AccountExportPartition> loadPartitions(Long userId) {
        List<AccountExportPartition> raw = sources.stream()
                .flatMap(source -> source.export(userId).stream())
                .toList();
        if (raw.isEmpty()) {
            throw new IllegalStateException("导出分区不能为空");
        }
        Set<Integer> seenOrders = new HashSet<>();
        Set<String> seenPartitions = new HashSet<>();
        for (AccountExportPartition p : raw) {
            if (!StringUtils.hasText(p.partition())) {
                throw new IllegalStateException("导出分区名不能为空");
            }
            if (!seenOrders.add(p.order())) {
                throw new IllegalStateException("导出分区 order 重复: " + p.order());
            }
            if (!seenPartitions.add(p.partition())) {
                throw new IllegalStateException("导出分区名重复: " + p.partition());
            }
        }
        if (!seenPartitions.containsAll(EXPECTED_PARTITIONS)) {
            Set<String> missing = new HashSet<>(EXPECTED_PARTITIONS);
            missing.removeAll(seenPartitions);
            throw new IllegalStateException("导出分区缺失: " + missing);
        }
        return raw.stream()
                .sorted(Comparator.comparingInt(AccountExportPartition::order))
                .toList();
    }

    private void writeZip(List<AccountExportPartition> partitions, Path temp) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(
                Files.newOutputStream(temp), StandardCharsets.UTF_8)) {
            for (AccountExportPartition partition : partitions) {
                zip.putNextEntry(new ZipEntry(partition.partition() + ".json"));
                objectMapper.writerWithDefaultPrettyPrinter()
                        .writeValue(new NonClosingOutputStream(zip),
                                partition.rows() == null ? List.of() : partition.rows());
                zip.closeEntry();
            }
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (Exception ignored) {
            // 临时文件清理失败不改变导出状态
        }
    }

    private static String sanitize(Throwable error) {
        String message = error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : ": " + error.getMessage());
        int[] points = message.codePoints().toArray();
        return points.length <= 200 ? message : new String(points, 0, 199) + "…";
    }

    /** Jackson 默认会在写完 OutputStream 后 close，这里保护 ZipOutputStream 的 entry 语义。 */
    private static final class NonClosingOutputStream extends OutputStream {
        private final OutputStream delegate;

        private NonClosingOutputStream(OutputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            delegate.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() {
            // ZipOutputStream 由 try-with-resources 统一关闭
        }
    }
}
