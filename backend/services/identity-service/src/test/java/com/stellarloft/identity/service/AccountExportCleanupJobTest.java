package com.stellarloft.identity.service;

import com.stellarloft.common.redis.InMemoryLeaseLock;
import com.stellarloft.identity.config.AccountExportProperties;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.map.AccountExportMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.stream.LongStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AccountExportCleanupJobTest {

    @Test
    void skipsLockContentionAndDrainsBeyondFirstBatch() {
        var lock = new InMemoryLeaseLock();
        var mapper = mock(AccountExportMapper.class);
        var archive = mock(ExportArchiveStore.class);
        var job = new AccountExportCleanupJob(mapper, archive, new AccountExportProperties(), lock);

        try (var ignored = lock.tryAcquire("stellar:identity:export-cleanup:lock", Duration.ofMinutes(5))
                .orElseThrow()) {
            job.cleanup();
            verifyNoInteractions(mapper, archive);
        }
        var firstBatch = LongStream.rangeClosed(1, 200).mapToObj(AccountExportCleanupJobTest::row).toList();
        when(mapper.selectExpiredCompleted(any(), eq(200))).thenReturn(firstBatch, List.of(row(201)));

        job.cleanup();

        verify(mapper, times(2)).selectExpiredCompleted(any(), eq(200));
        verify(archive).delete(201L);
        verify(mapper).deleteById(201L);
    }

    private static AccountExport row(long id) {
        var row = new AccountExport();
        row.setId(id);
        return row;
    }
}
