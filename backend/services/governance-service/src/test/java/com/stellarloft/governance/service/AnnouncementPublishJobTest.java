package com.stellarloft.governance.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.map.AnnouncementMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 公告定时发布清扫任务单测（身份侧 UserPunishmentExpiryJobTest 同口径）：
 * 多实例租约三态、游标推进、单条失败隔离与丢锁中止；
 * 唯一赢家语义由 publishDueById 的 DB 条件更新保证（真实 SQL 见 {@code AnnouncementSqlTest}）。
 */
class AnnouncementPublishJobTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);

    private final AnnouncementMapper announcementMapper = mock(AnnouncementMapper.class);
    private final AnnouncementService announcementService = mock(AnnouncementService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<RedisLeaseLock> lockProvider = mock(ObjectProvider.class);
    private final RedisLeaseLock leaseLock = mock(RedisLeaseLock.class);
    private final RedisLeaseLock.Lease lease = mock(RedisLeaseLock.Lease.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-29T04:00:00Z"), ZONE);

    private final AnnouncementPublishJob job = new AnnouncementPublishJob(
            announcementMapper, announcementService, lockProvider, clock);

    @BeforeEach
    void setUp() {
        // 默认「没有 Redis」：单机 / 测试环境定时发布必须照常执行
        when(lockProvider.getIfAvailable()).thenReturn(null);
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt())).thenReturn(List.of());
    }

    @Test
    void runsLocklessWithoutRedisAndPassesScanTimestampToEachRow() {
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt()))
                .thenReturn(List.of(dueAnnouncement(1L), dueAnnouncement(2L)), List.of());
        when(announcementService.publishDueById(anyLong(), any())).thenReturn(true);

        job.sweep();

        verify(announcementService).publishDueById(1L, NOW);
        verify(announcementService).publishDueById(2L, NOW);
        verifyNoInteractions(leaseLock);
    }

    @Test
    void skipsWhenAnotherInstanceHoldsTheLease() {
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(AnnouncementPublishJob.LOCK_KEY, Duration.ofMinutes(2)))
                .thenReturn(Optional.empty());

        job.sweep();

        verifyNoInteractions(announcementMapper, announcementService);
    }

    @Test
    void degradesToUnlockedRunWhenRedisThrows() {
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenThrow(new IllegalStateException("redis down"));
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt()))
                .thenReturn(List.of(dueAnnouncement(1L)), List.of());

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(announcementService).publishDueById(eq(1L), eq(NOW));
    }

    @Test
    void acquiresAndReleasesLeaseBetweenBatches() {
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenReturn(Optional.of(lease));
        when(lease.renew()).thenReturn(true);
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt()))
                .thenReturn(List.of(dueAnnouncement(1L)), List.of());

        job.sweep();

        verify(lease).close();
    }

    @Test
    void drainsDueRowsByCursorUntilShortBatch() {
        // 第一批占满 BATCH_SIZE（游标推进到最后一条 id），第二批不满一批即结束
        List<Announcement> fullBatch = LongStream.rangeClosed(1, AnnouncementPublishJob.BATCH_SIZE)
                .mapToObj(this::dueAnnouncement)
                .toList();
        List<Announcement> shortBatch = List.of(
                dueAnnouncement(AnnouncementPublishJob.BATCH_SIZE + 1L),
                dueAnnouncement(AnnouncementPublishJob.BATCH_SIZE + 2L),
                dueAnnouncement(AnnouncementPublishJob.BATCH_SIZE + 3L));
        when(announcementMapper.selectDueScheduled(any(), anyLong(), eq(AnnouncementPublishJob.BATCH_SIZE)))
                .thenReturn(fullBatch, shortBatch);
        when(announcementService.publishDueById(anyLong(), any())).thenReturn(true);

        job.sweep();

        InOrder inOrder = inOrder(announcementMapper);
        inOrder.verify(announcementMapper).selectDueScheduled(NOW, 0L, AnnouncementPublishJob.BATCH_SIZE);
        inOrder.verify(announcementMapper).selectDueScheduled(NOW, AnnouncementPublishJob.BATCH_SIZE,
                AnnouncementPublishJob.BATCH_SIZE);
        inOrder.verifyNoMoreInteractions();
        verify(announcementService).publishDueById(1L, NOW);
        verify(announcementService).publishDueById((long) AnnouncementPublishJob.BATCH_SIZE, NOW);
        verify(announcementService).publishDueById((long) AnnouncementPublishJob.BATCH_SIZE + 3, NOW);
        verify(announcementService, times(AnnouncementPublishJob.BATCH_SIZE + 3)).publishDueById(anyLong(), any());
    }

    @Test
    void renewsLeaseAfterEachFullBatchAndAbortsWhenRenewalFails() {
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenReturn(Optional.of(lease));
        when(lease.renew()).thenReturn(false);
        List<Announcement> fullBatch = LongStream.rangeClosed(1, AnnouncementPublishJob.BATCH_SIZE)
                .mapToObj(this::dueAnnouncement)
                .toList();
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt())).thenReturn(fullBatch, fullBatch);
        when(announcementService.publishDueById(anyLong(), any())).thenReturn(true);

        assertThatCode(job::sweep).doesNotThrowAnyException();

        // 丢锁后不再取下一批，但本批已处理的行照常完成
        verify(announcementMapper, times(1)).selectDueScheduled(any(), anyLong(), anyInt());
        verify(announcementService, times(AnnouncementPublishJob.BATCH_SIZE)).publishDueById(anyLong(), any());
        verify(lease).close();
    }

    @Test
    void singleRowFailureDoesNotAbortRemainingRowsInTheSameBatch() {
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt()))
                .thenReturn(List.of(dueAnnouncement(1L), dueAnnouncement(2L), dueAnnouncement(3L)), List.of());
        when(announcementService.publishDueById(eq(2L), any())).thenThrow(new IllegalStateException("db blip"));

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(announcementService).publishDueById(1L, NOW);
        verify(announcementService).publishDueById(3L, NOW);
    }

    @Test
    void lostRowsAreSkippedQuietlyWithoutAbortingTheBatch() {
        // publishDueById 返回 false = 输家（另一实例已发布），不算失败也不计入
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt()))
                .thenReturn(List.of(dueAnnouncement(1L), dueAnnouncement(2L)), List.of());
        when(announcementService.publishDueById(anyLong(), any())).thenReturn(false);

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(announcementService).publishDueById(1L, NOW);
        verify(announcementService).publishDueById(2L, NOW);
    }

    @Test
    void sweepWithNoDueRowsTouchesServiceNotAtAll() {
        when(announcementMapper.selectDueScheduled(any(), anyLong(), anyInt())).thenReturn(List.of());

        job.sweep();

        verify(announcementMapper).selectDueScheduled(NOW, 0L, AnnouncementPublishJob.BATCH_SIZE);
        verifyNoInteractions(announcementService);
    }

    @Test
    void fetchFailureIsLoggedAndDoesNotBubbleUpToScheduler() {
        doThrow(new org.springframework.dao.DataAccessException("boom") {
        }).when(announcementMapper).selectDueScheduled(any(), anyLong(), anyInt());
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenReturn(Optional.of(lease));

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(lease).close();
    }

    /** 到期排期公告种子（状态与到点时间由 SQL 扫描条件保证，任务不校验行内容） */
    private Announcement dueAnnouncement(long id) {
        Announcement announcement = new Announcement();
        announcement.setId(id);
        announcement.setTitle("公告 " + id);
        announcement.setStatus(Announcement.STATUS_SCHEDULED);
        announcement.setScheduledPublishAt(NOW.minusMinutes(1));
        return announcement;
    }
}
