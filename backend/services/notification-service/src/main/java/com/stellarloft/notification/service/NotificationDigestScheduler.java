package com.stellarloft.notification.service;

import com.stellarloft.notification.converter.NotificationDigestScheduleConverter.Status;
import com.stellarloft.notification.domain.service.DigestWindow;
import com.stellarloft.notification.entity.NotificationDigestSchedule;
import com.stellarloft.notification.map.NotificationDigestScheduleMapper;
import com.stellarloft.notification.map.NotificationDigestSettingMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** 通知摘要调度器：持久游标、单行租约与有界用户重试。 */
@Slf4j
@Component
public class NotificationDigestScheduler {

    public static final int BATCH_SIZE = 200;
    static final int MAX_USER_ATTEMPTS = 2;
    private static final String RUNNING = "RUNNING";
    private static final String DONE = "DONE";

    private final NotificationDigestSettingMapper settingMapper;
    private final NotificationDigestScheduleMapper scheduleMapper;
    private final NotificationDigestService digestService;
    private final int tickUserLimit;
    private final long leaseSeconds;
    private final String leaseOwner;
    private final Clock clock;
    private final AtomicLong backlogCandidates = new AtomicLong();
    private final AtomicLong cursor = new AtomicLong();
    private final Map<Status, AtomicInteger> scheduleStates;
    private final Counter leaseRenewalFailures;
    private final Counter cursorWraps;
    private final Counter cursorAdvanceFailures;
    private final Counter finishFailures;

    @Autowired
    public NotificationDigestScheduler(NotificationDigestSettingMapper settingMapper,
                                       NotificationDigestScheduleMapper scheduleMapper,
                                       NotificationDigestService digestService,
                                       @Value("${stellar.notification.digest.tick-user-limit:1000}") int tickUserLimit,
                                       @Value("${stellar.notification.digest.lease-seconds:900}") long leaseSeconds,
                                       @Value("${stellar.notification.digest.lease-owner:}") String configuredOwner,
                                       MeterRegistry meterRegistry) {
        this(settingMapper, scheduleMapper, digestService, tickUserLimit, leaseSeconds, configuredOwner,
                meterRegistry, Clock.system(DigestWindow.ZONE));
    }

    NotificationDigestScheduler(NotificationDigestSettingMapper settingMapper,
                                NotificationDigestScheduleMapper scheduleMapper,
                                NotificationDigestService digestService,
                                int tickUserLimit, long leaseSeconds, String configuredOwner,
                                MeterRegistry meterRegistry, Clock clock) {
        this.settingMapper = settingMapper;
        this.scheduleMapper = scheduleMapper;
        this.digestService = digestService;
        this.tickUserLimit = Math.max(1, tickUserLimit);
        this.leaseSeconds = Math.max(30L, leaseSeconds);
        String prefix = configuredOwner == null || configuredOwner.isBlank()
                ? "notification" : configuredOwner.trim();
        this.leaseOwner = prefix + "-" + UUID.randomUUID();
        this.clock = clock;
        Gauge.builder("notification.digest.backlog.candidates", backlogCandidates, AtomicLong::get)
                .description("Due digest candidates at or after the persisted cursor")
                .register(meterRegistry);
        Gauge.builder("notification.digest.schedule.cursor", cursor, AtomicLong::get)
                .description("Last successfully persisted digest user cursor")
                .register(meterRegistry);
        scheduleStates = Map.of(
                Status.IDLE, registerStateGauge(meterRegistry, Status.IDLE),
                Status.RUNNING, registerStateGauge(meterRegistry, Status.RUNNING),
                Status.DONE, registerStateGauge(meterRegistry, Status.DONE));
        leaseRenewalFailures = Counter.builder("notification.digest.lease.renewal.failed")
                .description("Digest lease renewals rejected or failed").register(meterRegistry);
        cursorWraps = Counter.builder("notification.digest.cursor.wrap")
                .description("Digest cursor wraps to the beginning of a period").register(meterRegistry);
        cursorAdvanceFailures = Counter.builder("notification.digest.cursor.advance.failed")
                .description("Digest cursor updates rejected or failed").register(meterRegistry);
        finishFailures = Counter.builder("notification.digest.schedule.finish.failed")
                .description("Digest schedule finish updates rejected or failed").register(meterRegistry);
    }

    private static AtomicInteger registerStateGauge(MeterRegistry registry, Status status) {
        AtomicInteger value = new AtomicInteger();
        Gauge.builder("notification.digest.schedule.state", value, AtomicInteger::get)
                .tag("status", status.name())
                .description("Persisted digest schedule state")
                .register(registry);
        return value;
    }

    @Scheduled(cron = "${stellar.notification.digest.cron:0 */5 * * * *}", zone = "Asia/Shanghai")
    public void scheduledTick() {
        tick(LocalDateTime.now(clock));
    }

    public void tick(LocalDateTime now) {
        LocalDateTime period = now.truncatedTo(ChronoUnit.HOURS);
        LocalDateTime leaseUntil = now.plusSeconds(leaseSeconds);
        if (scheduleMapper.claimLease(period, leaseOwner, leaseUntil, now) == 0) {
            return;
        }
        NotificationDigestSchedule schedule = scheduleMapper.selectSchedule();
        if (schedule == null || !leaseOwner.equals(schedule.getLeaseOwner()) || !RUNNING.equals(schedule.getStatus())
                || schedule.getLeaseUntil() == null || schedule.getLeaseUntil().isBefore(now)) {
            return;
        }
        setScheduleState(schedule.getStatus());
        if (period.equals(schedule.getPeriod()) && DONE.equals(schedule.getStatus())) {
            return;
        }

        long afterUserId = period.equals(schedule.getPeriod()) && schedule.getLastUserId() != null
                ? schedule.getLastUserId() : 0L;
        cursor.set(afterUserId);
        Set<Long> exhausted = new HashSet<>();
        boolean wrapped = false;
        boolean completed = false;
        int processed = 0;
        int generated = 0;
        updateBacklog(now, period, afterUserId, exhausted);

        while (processed < tickUserLimit) {
            int limit = Math.min(BATCH_SIZE, tickUserLimit - processed);
            List<Long> userIds = settingMapper.findDueUserIds(now.getHour(), now.getDayOfWeek().getValue(),
                    period, afterUserId, limit, exhausted);
            if (userIds.isEmpty()) {
                if (!wrapped && afterUserId > 0L) {
                    wrapped = true;
                    cursorWraps.increment();
                    afterUserId = 0L;
                    if (advanceCursor(period, 0L) == 0) {
                        return;
                    }
                    cursor.set(0L);
                    updateBacklog(now, period, afterUserId, exhausted);
                    continue;
                }
                completed = true;
                break;
            }
            for (Long userId : userIds) {
                if (processed >= tickUserLimit) {
                    break;
                }
                // 每个用户处理前都以当前时钟续租；不能沿用 tick 开始时间或上一个用户的租约。
                LocalDateTime userNow = LocalDateTime.now(clock);
                if (!renewLease(period, userNow)) {
                    return;
                }
                boolean succeeded = false;
                for (int attempt = 1; attempt <= MAX_USER_ATTEMPTS && !succeeded; attempt++) {
                    try {
                        boolean created = digestService.generateScheduled(userId, userNow);
                        succeeded = true;
                        if (created) {
                            generated++;
                        }
                    } catch (Exception e) {
                        log.warn("通知摘要生成失败: userId={}, attempt={}", userId, attempt, e);
                    }
                }
                if (!succeeded) {
                    exhausted.add(userId);
                }
                processed++;
                afterUserId = userId;
                if (advanceCursor(period, userId) == 0) {
                    return;
                }
                cursor.set(userId);
            }
            updateBacklog(now, period, afterUserId, exhausted);
        }

        if (completed) {
            if (finish(period) == 0) {
                return;
            }
            setScheduleState(DONE);
            updateBacklog(now, period, afterUserId, exhausted);
            log.info("通知摘要调度完成: period={}, processed={}, generated={}, wrapped={}",
                    period, processed, generated, wrapped);
        } else {
            updateBacklog(now, period, afterUserId, exhausted);
            if (scheduleMapper.yieldLease(period, leaseOwner, LocalDateTime.now(clock)) == 1) {
                setScheduleState("IDLE");
            }
            log.info("通知摘要调度达到单 tick 上限: period={}, processed={}, generated={}",
                    period, processed, generated);
        }
    }

    private boolean renewLease(LocalDateTime period, LocalDateTime now) {
        try {
            if (scheduleMapper.renewLease(period, leaseOwner, now.plusSeconds(leaseSeconds), now) > 0) {
                return true;
            }
        } catch (RuntimeException e) {
            leaseRenewalFailures.increment();
            log.warn("通知摘要租约续租异常: period={}", period, e);
            return false;
        }
        leaseRenewalFailures.increment();
        log.warn("通知摘要租约续租被拒绝，调度停止: period={}", period);
        return false;
    }

    private int advanceCursor(LocalDateTime period, long userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            int updated = scheduleMapper.advanceCursor(period, leaseOwner, userId,
                    now.plusSeconds(leaseSeconds), now);
            if (updated == 0) {
                cursorAdvanceFailures.increment();
            }
            return updated;
        } catch (RuntimeException e) {
            cursorAdvanceFailures.increment();
            throw e;
        }
    }

    private int finish(LocalDateTime period) {
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            int updated = scheduleMapper.finish(period, leaseOwner, now);
            if (updated == 0) {
                finishFailures.increment();
            }
            return updated;
        } catch (RuntimeException e) {
            finishFailures.increment();
            throw e;
        }
    }

    private void updateBacklog(LocalDateTime now, LocalDateTime period, long afterUserId, Set<Long> exhausted) {
        try {
            backlogCandidates.set(settingMapper.countDueUserIds(now.getHour(), now.getDayOfWeek().getValue(),
                    period, afterUserId, exhausted));
        } catch (RuntimeException e) {
            // 指标采集不能影响可靠调度；保留上一次可靠聚合值。
            log.debug("摘要待处理指标采集失败: period={}", period, e);
        }
    }

    private void setScheduleState(String status) {
        Status selected = Status.fromDatabase(status);
        scheduleStates.forEach((state, gauge) -> gauge.set(state == selected ? 1 : 0));
    }
}
