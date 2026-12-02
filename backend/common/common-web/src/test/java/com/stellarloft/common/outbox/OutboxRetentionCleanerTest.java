package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxRetentionCleanerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 4, 15);

    private final OutboxMapper outboxMapper = mock(OutboxMapper.class);
    private final OutboxProperties properties = new OutboxProperties();
    private final OutboxRetentionCleaner cleaner = new OutboxRetentionCleaner(outboxMapper, properties);

    @Test
    void drainsUntilAShortBatchInsteadOfDeletingOnlyOneBatch() {
        when(outboxMapper.deleteSentBefore(eq("content"), any(), anyInt()))
                .thenReturn(500).thenReturn(500).thenReturn(37);
        when(outboxMapper.deleteFailedBefore(eq("content"), any(), anyInt())).thenReturn(0);

        assertThat(cleaner.cleanupOutbox("content", NOW)).isEqualTo(1037);

        verify(outboxMapper, times(3)).deleteSentBefore(eq("content"), any(), eq(500));
    }

    @Test
    void drainsSkippedInBatches() {
        when(outboxMapper.deleteSkippedBefore("content", NOW.minusDays(7), 500)).thenReturn(500, 7);
        assertThat(cleaner.cleanupOutbox("content", NOW)).isEqualTo(507);
        verify(outboxMapper, times(2)).deleteSkippedBefore("content", NOW.minusDays(7), 500);
    }

    @Test
    void stopsAtBatchCeilingWhenBacklogExceedsOneRun() {
        when(outboxMapper.deleteSentBefore(eq("content"), any(), anyInt())).thenReturn(500);
        when(outboxMapper.deleteFailedBefore(eq("content"), any(), anyInt())).thenReturn(0);

        assertThat(cleaner.cleanupOutbox("content", NOW)).isEqualTo(10_000);

        // 必须在上限处停止，否则单次任务会长时间占着 DB 并与 OutboxDispatcher 争锁
        verify(outboxMapper, times(20)).deleteSentBefore(eq("content"), any(), eq(500));
    }

    @Test
    void inboxCleanupUsesInboxRetentionAndBatchSize() {
        when(outboxMapper.deleteInboxBefore(eq("notification"), any(), anyInt())).thenReturn(12);

        assertThat(cleaner.cleanupInbox("notification", NOW)).isEqualTo(12);

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(outboxMapper).deleteInboxBefore(eq("notification"), cutoff.capture(), eq(500));
        assertThat(cutoff.getValue()).isEqualTo(NOW.minusDays(properties.getInboxRetentionDays()));
    }

    @Test
    void sentUsesRetentionDaysWhileFailedAndInboxUseInboxRetention() {
        when(outboxMapper.deleteSentBefore(anyString(), any(), anyInt())).thenReturn(0);
        when(outboxMapper.deleteFailedBefore(anyString(), any(), anyInt())).thenReturn(0);
        when(outboxMapper.deleteInboxBefore(anyString(), any(), anyInt())).thenReturn(0);

        cleaner.cleanupOutbox("identity", NOW);
        cleaner.cleanupInbox("identity", NOW);

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(outboxMapper).deleteSentBefore(eq("identity"), cutoff.capture(), eq(500));
        assertThat(cutoff.getValue()).isEqualTo(NOW.minusDays(7));
        verify(outboxMapper).deleteFailedBefore(eq("identity"), cutoff.capture(), eq(500));
        assertThat(cutoff.getValue()).isEqualTo(NOW.minusDays(30));
        verify(outboxMapper).deleteInboxBefore(eq("identity"), cutoff.capture(), eq(500));
        assertThat(cutoff.getValue()).isEqualTo(NOW.minusDays(30));
    }

    @Test
    void zeroOrNegativeConfigurationIsClampedInsteadOfLoopingForever() {
        properties.setCleanupBatchSize(0);
        properties.setCleanupMaxBatches(0);
        when(outboxMapper.deleteSentBefore(eq("content"), any(), anyInt())).thenReturn(1);
        when(outboxMapper.deleteFailedBefore(eq("content"), any(), anyInt())).thenReturn(0);

        // batchSize 兜底为 1：删满 1 行即等于「删满一批」，于是跑满 1 批后停止
        assertThat(cleaner.cleanupOutbox("content", NOW)).isEqualTo(1);

        verify(outboxMapper, times(1)).deleteSentBefore(eq("content"), any(), eq(1));
        verify(outboxMapper, never()).deleteSentBefore(eq("content"), any(), eq(0));
    }

    @Test
    void singleTableFailureDoesNotAbortTheOtherTables() {
        when(outboxMapper.deleteSentBefore(eq("content"), any(), anyInt()))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        when(outboxMapper.deleteFailedBefore(eq("content"), any(), anyInt())).thenReturn(4);

        // 迁移未执行 / DB 瞬断时不能向上抛：SENT 的失败不该饿死 FAILED 与 Inbox 的清理
        assertThat(cleaner.cleanupOutbox("content", NOW)).isEqualTo(4);
        verify(outboxMapper, times(1)).deleteSentBefore(eq("content"), any(), anyInt());
    }

    @Test
    void inboxFailureIsSwallowedAndReportsZero() {
        when(outboxMapper.deleteInboxBefore(eq("notification"), any(), anyInt()))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThat(cleaner.cleanupInbox("notification", NOW)).isZero();
    }
}
