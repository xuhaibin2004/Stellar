package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.AccountExportMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.AccountExportDownload;
import com.stellarloft.identity.service.AccountExportProcessor;
import com.stellarloft.identity.service.ExportArchiveStore;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.ArrayDeque;
import java.util.Queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AccountExportServiceImplTest {

    private final AccountExportMapper exportMapper = mock(AccountExportMapper.class);
    private final AccountExportProcessor processor = mock(AccountExportProcessor.class);
    private final ExportArchiveStore archiveStore = mock(ExportArchiveStore.class);
    private final AccountExportProperties properties = new AccountExportProperties();
    private final UserMapper userMapper = mock(UserMapper.class);
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AccountExportServiceImpl service =
            new AccountExportServiceImpl(exportMapper, processor, archiveStore, properties,
                    userMapper, tasks::add, transactions);

    @Test
    void submitsOnlyAfterCommitAndRejectsAnOpenExport() {
        User user = new User();
        user.setStatus(User.STATUS_ACTIVE);
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(exportMapper.selectCount(any())).thenReturn(0L, 1L);
        when(exportMapper.selectList(any())).thenReturn(List.of());
        TransactionStatus status = mock(TransactionStatus.class);
        when(transactions.getTransaction(any())).thenReturn(status);
        doAnswer(call -> {
            assertThat(tasks).isEmpty();
            return null;
        }).when(transactions).commit(status);
        when(exportMapper.insert(any(AccountExport.class))).thenAnswer(call -> {
            call.<AccountExport>getArgument(0).setId(3L);
            return 1;
        });

        assertThat(service.request(7L).status()).isEqualTo("PENDING");
        verifyNoInteractions(processor);
        tasks.remove().run();
        verify(processor).process(3L, 7L);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.request(7L))
                .isInstanceOf(com.stellarloft.common.api.BizException.class);
        assertThat(tasks).isEmpty();
    }

    @Test
    void downloadReadsArchiveBeforeLocalFile() throws Exception {
        AccountExport row = new AccountExport();
        row.setId(3L);
        row.setUserId(7L);
        row.setStatus("COMPLETED");
        row.setCreatedAt(LocalDateTime.now());
        when(exportMapper.selectList(any())).thenReturn(List.of(row));
        when(archiveStore.find(3L)).thenReturn(new byte[]{1, 2, 3});

        AccountExportDownload download = service.download(7L);

        assertThat(download.fileSize()).isEqualTo(3);
        assertThat(download.resource().getInputStream().readAllBytes()).containsExactly(1, 2, 3);
    }
}
