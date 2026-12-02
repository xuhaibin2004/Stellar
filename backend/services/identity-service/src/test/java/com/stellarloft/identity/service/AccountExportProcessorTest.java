package com.stellarloft.identity.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.identity.api.AccountExportPartition;
import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.map.AccountExportMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountExportProcessorTest {

    @TempDir
    Path tempDir;

    private final AccountExportMapper exportMapper = mock(AccountExportMapper.class);
    private final ExportArchiveStore archiveStore = mock(ExportArchiveStore.class);
    private final AccountExportProperties properties = new AccountExportProperties();
    private final org.springframework.transaction.PlatformTransactionManager transactionManager =
            mock(org.springframework.transaction.PlatformTransactionManager.class);

    @org.junit.jupiter.api.BeforeEach
    void setUpTransactionManager() {
        when(transactionManager.getTransaction(any()))
                .thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
    }

    @Test
    void aggregatesAllSourcesAndStoresZipInArchive() throws Exception {
        properties.setExportDir(tempDir.toString());
        when(exportMapper.markRunning(1L)).thenReturn(1);
        when(exportMapper.markCompleted(eq(1L), any(), anyLong(), any(LocalDateTime.class))).thenReturn(1);

        List<AccountExportSource> sources = List.of(
                userId -> List.of(new AccountExportPartition("profile", 10,
                        List.of(Map.of("id", userId)))),
                userId -> List.of(
                        new AccountExportPartition("posts", 20, List.of(Map.of("id", 1))),
                        new AccountExportPartition("questions", 30, List.of()),
                        new AccountExportPartition("answers", 40, List.of()),
                        new AccountExportPartition("comments", 50, List.of()),
                        new AccountExportPartition("votes", 60, List.of()),
                        new AccountExportPartition("engagement", 70, List.of())),
                userId -> List.of(
                        new AccountExportPartition("messages", 80, List.of()),
                        new AccountExportPartition("notifications", 90, List.of())),
                userId -> List.of(new AccountExportPartition("reputation", 100, List.of())));
        AccountExportProcessor processor = new AccountExportProcessor(
                exportMapper, new ObjectMapper(), properties, archiveStore, sources, transactionManager);

        processor.process(1L, 7L);

        ArgumentCaptor<byte[]> content = ArgumentCaptor.forClass(byte[].class);
        verify(archiveStore).save(eq(1L), eq(7L), content.capture());
        List<String> entries = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content.getValue()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.add(entry.getName());
            }
        }
        assertThat(entries).containsExactly("profile.json", "posts.json", "questions.json", "answers.json",
                "comments.json", "votes.json", "engagement.json", "messages.json",
                "notifications.json", "reputation.json");
        assertThat(Files.exists(tempDir.resolve("7/1.zip.tmp"))).isFalse();
        verify(exportMapper).markCompleted(eq(1L), eq(null), anyLong(), any(LocalDateTime.class));
    }

    @Test
    void duplicateOrderFailsWithoutArchive() {
        properties.setExportDir(tempDir.toString());
        when(exportMapper.markRunning(1L)).thenReturn(1);
        List<AccountExportSource> sources = List.of(
                userId -> List.of(new AccountExportPartition("a", 10, List.of())),
                userId -> List.of(new AccountExportPartition("b", 10, List.of())));
        AccountExportProcessor processor = new AccountExportProcessor(
                exportMapper, new ObjectMapper(), properties, archiveStore, sources, transactionManager);

        processor.process(1L, 7L);

        verify(exportMapper).markFailed(eq(1L), contains("order"), any(LocalDateTime.class));
        verify(archiveStore, never()).save(anyLong(), anyLong(), any());
    }

    @Test
    void oversizedZipFails() {
        properties.setExportDir(tempDir.toString());
        properties.setMaxBytes(8);
        when(exportMapper.markRunning(1L)).thenReturn(1);
        List<AccountExportSource> sources = List.of(
                userId -> List.of(new AccountExportPartition("profile", 10,
                        List.of(Map.of("text", "0123456789")))),
                userId -> List.of(
                        new AccountExportPartition("posts", 20, List.of()),
                        new AccountExportPartition("questions", 30, List.of()),
                        new AccountExportPartition("answers", 40, List.of()),
                        new AccountExportPartition("comments", 50, List.of()),
                        new AccountExportPartition("votes", 60, List.of()),
                        new AccountExportPartition("engagement", 70, List.of()),
                        new AccountExportPartition("messages", 80, List.of()),
                        new AccountExportPartition("notifications", 90, List.of()),
                        new AccountExportPartition("reputation", 100, List.of())));
        AccountExportProcessor processor = new AccountExportProcessor(
                exportMapper, new ObjectMapper(), properties, archiveStore, sources, transactionManager);

        processor.process(1L, 7L);

        verify(exportMapper).markFailed(eq(1L), contains("上限"), any(LocalDateTime.class));
        verify(archiveStore, never()).save(anyLong(), anyLong(), any());
    }
    @Test
    void remoteFailureRunsOutsideTransactionAndMarksFailed() {
        properties.setExportDir(tempDir.toString());
        when(exportMapper.markRunning(1L)).thenReturn(1);
        AccountExportSource failing = userId -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive()).isFalse();
            throw new IllegalStateException("remote export unavailable");
        };
        new AccountExportProcessor(exportMapper, new ObjectMapper(), properties, archiveStore,
                List.of(failing), transactionManager).process(1L, 7L);
        verify(exportMapper).markFailed(eq(1L), eq("IllegalStateException: remote export unavailable"),
                any(LocalDateTime.class));
        assertThat(Files.exists(tempDir.resolve("7/1.zip.tmp"))).isFalse();
    }
}
