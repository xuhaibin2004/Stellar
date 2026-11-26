package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.map.AccountExportMapper;
import com.stellarloft.identity.service.AccountExportDownload;
import com.stellarloft.identity.service.AccountExportProcessor;
import com.stellarloft.identity.service.ExportArchiveStore;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountExportServiceImplTest {

    private final AccountExportMapper exportMapper = mock(AccountExportMapper.class);
    private final AccountExportProcessor processor = mock(AccountExportProcessor.class);
    private final ExportArchiveStore archiveStore = mock(ExportArchiveStore.class);
    private final AccountExportProperties properties = new AccountExportProperties();
    private final AccountExportServiceImpl service =
            new AccountExportServiceImpl(exportMapper, processor, archiveStore, properties);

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
