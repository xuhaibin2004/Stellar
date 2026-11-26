package com.stellarloft.notification.service;

import com.stellarloft.notification.entity.NotificationDigestSchedule;
import com.stellarloft.notification.map.NotificationDigestScheduleMapper;
import com.stellarloft.notification.map.NotificationDigestSettingMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationDigestSchedulerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 10, 5);
    private static final LocalDateTime PERIOD = NOW.truncatedTo(ChronoUnit.HOURS);

    @Test
    void resumesPersistentCursorAndWrapsOnceInFairOrder() {
        Fixture fixture = new Fixture(10, 150L, List.of(10L, 20L, 200L));

        fixture.scheduler.tick(NOW);

        assertThat(fixture.processed).containsExactly(200L, 10L, 20L);
        verify(fixture.scheduleMapper).advanceCursor(eq(PERIOD), any(), eq(0L), any(), eq(NOW));
        verify(fixture.scheduleMapper).finish(any(), any(), eq(NOW));
    }

    @Test
    void configuredTickLimitStopsWithoutMarkingDone() {
        Fixture fixture = new Fixture(2, 0L, List.of(1L, 2L, 3L));

        fixture.scheduler.tick(NOW);

        assertThat(fixture.processed).containsExactly(1L, 2L);
        verify(fixture.scheduleMapper, never()).finish(any(), any(), any());
        ArgumentCaptor<Long> cursor = ArgumentCaptor.forClass(Long.class);
        verify(fixture.scheduleMapper, times(2)).advanceCursor(any(), any(), cursor.capture(), any(), any());
        assertThat(cursor.getAllValues()).containsExactly(1L, 2L);
    }

    @Test
    void failedUserGetsBoundedRetriesAndDoesNotStarveOthersOnWrap() {
        Fixture fixture = new Fixture(10, 0L, List.of(5L, 6L));
        when(fixture.digestService.generateScheduled(eq(5L), eq(NOW)))
                .thenThrow(new IllegalStateException("temporary"))
                .thenAnswer(inv -> {
                    fixture.processed.add(5L);
                    fixture.handled.add(5L);
                    return true;
                });

        fixture.scheduler.tick(NOW);

        assertThat(fixture.processed).containsExactly(5L, 6L);
        verify(fixture.digestService, times(2)).generateScheduled(eq(5L), eq(NOW));
        verify(fixture.digestService).generateScheduled(eq(6L), eq(NOW));
        verify(fixture.scheduleMapper).finish(any(), any(), eq(NOW));
    }

    @Test
    void permanentlyFailingUserIsRetriedOnlyTwiceInOneTick() {
        Fixture fixture = new Fixture(10, 0L, List.of(5L));
        when(fixture.digestService.generateScheduled(eq(5L), eq(NOW)))
                .thenThrow(new IllegalStateException("permanent"));

        fixture.scheduler.tick(NOW);

        verify(fixture.digestService, times(2)).generateScheduled(eq(5L), eq(NOW));
        verify(fixture.scheduleMapper).finish(any(), any(), eq(NOW));
    }

    @Test
    void unclaimedLeaseDoesNoWork() {
        NotificationDigestSettingMapper settingMapper = mock(NotificationDigestSettingMapper.class);
        NotificationDigestScheduleMapper scheduleMapper = mock(NotificationDigestScheduleMapper.class);
        NotificationDigestService digestService = mock(NotificationDigestService.class);
        NotificationDigestScheduler scheduler = new NotificationDigestScheduler(settingMapper, scheduleMapper,
                digestService, 10, 60, "test", new SimpleMeterRegistry(), fixedClock());

        scheduler.tick(NOW);

        verify(settingMapper, never()).findDueUserIds(anyInt(), anyInt(), any(), anyLong(), anyInt(), anyCollection());
        verify(digestService, never()).generateScheduled(any(), any());
    }

    @Test
    void lostLeaseAfterClaimStopsBeforeProcessingAnyUser() {
        NotificationDigestSettingMapper settingMapper = mock(NotificationDigestSettingMapper.class);
        NotificationDigestScheduleMapper scheduleMapper = mock(NotificationDigestScheduleMapper.class);
        NotificationDigestService digestService = mock(NotificationDigestService.class);
        when(scheduleMapper.claimLease(any(), any(), any(), any())).thenReturn(1);
        // 另一个实例在 claim 之后抢到了租约：owner 不匹配，本实例必须直接放弃
        NotificationDigestSchedule foreign = new NotificationDigestSchedule();
        foreign.setId(1L);
        foreign.setPeriod(PERIOD);
        foreign.setLastUserId(0L);
        foreign.setStatus("RUNNING");
        foreign.setLeaseOwner("other-instance");
        foreign.setLeaseUntil(NOW.plusMinutes(5));
        when(scheduleMapper.selectSchedule()).thenReturn(foreign);
        NotificationDigestScheduler scheduler = new NotificationDigestScheduler(settingMapper, scheduleMapper,
                digestService, 10, 60, "test", new SimpleMeterRegistry(), fixedClock());

        scheduler.tick(NOW);

        verify(settingMapper, never()).findDueUserIds(anyInt(), anyInt(), any(), anyLong(), anyInt(), anyCollection());
        verify(scheduleMapper, never()).advanceCursor(any(), any(), anyLong(), any(), any());
        verify(scheduleMapper, never()).finish(any(), any(), any());
    }

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-11-26T02:05:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    private static final class Fixture {
        private final NotificationDigestSettingMapper settingMapper = mock(NotificationDigestSettingMapper.class);
        private final NotificationDigestScheduleMapper scheduleMapper = mock(NotificationDigestScheduleMapper.class);
        private final NotificationDigestService digestService = mock(NotificationDigestService.class);
        private final NotificationDigestScheduler scheduler;
        private final List<Long> due;
        private final Set<Long> handled = new HashSet<>();
        private final List<Long> processed = new ArrayList<>();
        private final AtomicReference<String> owner = new AtomicReference<>();
        private final AtomicReference<Long> persistedCursor = new AtomicReference<>(0L);

        private Fixture(int limit, long cursor, List<Long> due) {
            this.due = due;
            this.persistedCursor.set(cursor);
            this.scheduler = new NotificationDigestScheduler(settingMapper, scheduleMapper, digestService,
                    limit, 60, "test", new SimpleMeterRegistry(), fixedClock());
            when(scheduleMapper.claimLease(any(), any(), any(), any())).thenAnswer(inv -> {
                owner.set(inv.getArgument(1));
                return 1;
            });
            when(scheduleMapper.selectSchedule()).thenAnswer(inv -> {
                NotificationDigestSchedule schedule = new NotificationDigestSchedule();
                schedule.setId(1L);
                schedule.setPeriod(PERIOD);
                schedule.setLastUserId(persistedCursor.get());
                schedule.setStatus("RUNNING");
                schedule.setLeaseOwner(owner.get());
                schedule.setLeaseUntil(NOW.plusSeconds(60));
                return schedule;
            });
            when(scheduleMapper.renewLease(any(), any(), any(), any())).thenReturn(1);
            when(scheduleMapper.advanceCursor(any(), any(), anyLong(), any(), any())).thenAnswer(inv -> {
                persistedCursor.set(inv.getArgument(2));
                return 1;
            });
            when(scheduleMapper.finish(any(), any(), any())).thenReturn(1);
            when(settingMapper.findDueUserIds(anyInt(), anyInt(), any(), anyLong(), anyInt(), anyCollection()))
                    .thenAnswer(inv -> {
                        long after = inv.getArgument(3);
                        int batchLimit = inv.getArgument(4);
                        Collection<Long> excluded = inv.getArgument(5);
                        return due.stream()
                                .filter(id -> id > after && !handled.contains(id) && !excluded.contains(id))
                                .limit(batchLimit)
                                .toList();
                    });
            when(settingMapper.countDueUserIds(anyInt(), anyInt(), any(), anyLong(), anyCollection()))
                    .thenReturn((long) due.size());
            when(digestService.generateScheduled(any(), eq(NOW))).thenAnswer(inv -> {
                Long userId = inv.getArgument(0);
                processed.add(userId);
                handled.add(userId);
                return true;
            });
        }
    }
}
