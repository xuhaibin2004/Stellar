package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.converter.EmailOutboxConverter;
import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.mail.domain.service.MailErrors;
import com.stellarloft.mail.domain.service.MailTransport;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.MailUserDirectoryMapper;
import com.stellarloft.mail.service.EmailPreferenceService;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.support.MailMetrics;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 邮件投递调度器：claim → 复查 → 标记投递开始 → transport → 租约条件下 DB 确认。
 * 过期且已开始投递的租约只恢复为 DELIVERY_UNKNOWN，不自动重发。
 */
@Slf4j
@Component
public class EmailDispatcher {

    private static final String SKIP_UNKNOWN_CATEGORY = "UNKNOWN_CATEGORY";
    private static final String SKIP_USER_DELETED = "USER_DELETED";
    private static final String SKIP_PREFERENCE_OFF = "PREFERENCE_OFF";
    private static final String SKIP_SUPPRESSED = "SKIP_SUPPRESSED";

    /** 保留期清理的单批行数（与 SQL 的 LIMIT 一致） */
    static final int CLEANUP_BATCH_SIZE = 500;
    /** 单次定时任务最多清理多少批，避免一次跑太久占着 DB */
    static final int CLEANUP_MAX_BATCHES = 20;

    private final EmailOutboxMapper outboxMapper;
    private final MailUserDirectoryMapper userDirectoryMapper;
    private final EmailPreferenceService preferenceService;
    private final EmailSuppressionService suppressionService;
    private final MailTransport transport;
    private final MailProperties properties;
    private final EmailDeliveryFailureHandler failureHandler;
    private final Clock clock;
    private final Map<Long, Claim> activeClaims = new ConcurrentHashMap<>();
    private final ScheduledExecutorService leaseRenewer;

    public EmailDispatcher(EmailOutboxMapper outboxMapper, MailUserDirectoryMapper userDirectoryMapper,
                           EmailPreferenceService preferenceService, EmailSuppressionService suppressionService,
                           MailTransport transport, MailProperties properties,
                           EmailDeliveryFailureHandler failureHandler, Clock clock) {
        this.outboxMapper = outboxMapper;
        this.userDirectoryMapper = userDirectoryMapper;
        this.preferenceService = preferenceService;
        this.suppressionService = suppressionService;
        this.transport = transport;
        this.properties = properties;
        this.failureHandler = failureHandler;
        this.clock = clock;
        this.leaseRenewer = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "mail-lease-renewer");
            thread.setDaemon(true);
            return thread;
        });
        leaseRenewer.scheduleWithFixedDelay(this::renewActiveLeases,
                properties.getLeaseRenewIntervalMs(), properties.getLeaseRenewIntervalMs(), TimeUnit.MILLISECONDS);
    }

    @Scheduled(fixedDelayString = "${stellar.mail.dispatch-interval-ms:30000}")
    public void scheduledTick() {
        tick(LocalDateTime.now(clock));
    }

    /** 单测使用固定 Clock 控制投递动作时间，batchTime 控制本批选取范围 */
    public void tick(LocalDateTime batchTime) {
        int recovered = outboxMapper.recoverStuck(batchTime);
        List<Long> ids = outboxMapper.findPendingIds(batchTime, properties.getBatchSize());
        int sent = 0;
        int unknown = 0;
        int failed = 0;
        int skipped = 0;
        int deferred = 0;

        for (Long id : ids) {
            LocalDateTime actionNow = LocalDateTime.now(clock);
            String claimToken = UUID.randomUUID().toString();
            LocalDateTime leaseUntil = actionNow.plus(Duration.ofMillis(properties.getLeaseMs()));
            if (outboxMapper.claim(id, claimToken, actionNow, leaseUntil) == 0) {
                continue;
            }
            EmailOutbox row = outboxMapper.selectById(id);
            if (row == null) {
                continue;
            }
            Claim claim = new Claim(id, claimToken);
            activeClaims.put(id, claim);
            boolean started = false;
            try {
                if (row.getUserId() != null && userDirectoryMapper.findById(row.getUserId()).isEmpty()) {
                    skipped += outboxMapper.markSkipped(id, claimToken, SKIP_USER_DELETED, actionNow) > 0 ? 1 : 0;
                    continue;
                }
                MailCategory category = MailCategory.parse(row.getCategory());
                if (category == null) {
                    skipped += outboxMapper.markSkipped(id, claimToken, SKIP_UNKNOWN_CATEGORY, actionNow) > 0 ? 1 : 0;
                    continue;
                }
                boolean transactional = Integer.valueOf(1).equals(row.getTransactional());
                if (!transactional) {
                    if (category.isUnsubscribable() && suppressionService.isSuppressed(row.getToEmail())) {
                        skipped += outboxMapper.markSkipped(id, claimToken, SKIP_SUPPRESSED, actionNow) > 0 ? 1 : 0;
                        MailMetrics.suppressedSkipped();
                        continue;
                    }
                    if (!preferenceService.isEnabled(row.getUserId(), category)) {
                        skipped += outboxMapper.markSkipped(id, claimToken, SKIP_PREFERENCE_OFF, actionNow) > 0 ? 1 : 0;
                        continue;
                    }
                    if (category != MailCategory.SECURITY && category != MailCategory.TEST) {
                        Optional<LocalDateTime> quietEnd = preferenceService.quietEndFor(row.getUserId(), actionNow);
                        if (quietEnd.isPresent()) {
                            deferred += outboxMapper.deferQuiet(id, claimToken, quietEnd.get(), actionNow) > 0 ? 1 : 0;
                            continue;
                        }
                    }
                }
                if (outboxMapper.markDeliveryStarted(id, claimToken, actionNow) == 0) {
                    continue;
                }
                started = true;
                transport.send(EmailOutboxConverter.toMessage(row, properties.getFrom()));
                LocalDateTime confirmationNow = LocalDateTime.now(clock);
                try {
                    if (outboxMapper.markSent(id, claimToken, confirmationNow) == 0) {
                        markUnknown(id, claimToken, "DELIVERY_CONFIRMATION_REJECTED", confirmationNow);
                        MailMetrics.deliveryUnknown();
                        unknown++;
                    } else {
                        sent++;
                    }
                } catch (Exception confirmationError) {
                    markUnknown(id, claimToken, MailErrors.sanitize(confirmationError, row.getToEmail()), confirmationNow);
                    MailMetrics.deliveryUnknown();
                    unknown++;
                    log.warn("邮件投递确认异常: outboxId={}, error={}",
                            id, confirmationError.getClass().getSimpleName());
                }
            } catch (Exception e) {
                try {
                    EmailDeliveryFailureHandler.Result result =
                            failureHandler.handle(row, claimToken, e, started, LocalDateTime.now(clock));
                    if (result == EmailDeliveryFailureHandler.Result.UNKNOWN) {
                        unknown++;
                    } else if (result == EmailDeliveryFailureHandler.Result.FAILED) {
                        failed++;
                    }
                } catch (Exception handlingError) {
                    log.warn("邮件失败处理异常: outboxId={}, error={}",
                            id, handlingError.getClass().getSimpleName());
                }
            } finally {
                activeClaims.remove(id, claim);
            }
        }

        if (recovered + sent + unknown + failed + skipped + deferred > 0) {
            log.info("邮件投递: recovered={}, sent={}, unknown={}, failed={}, skipped={}, deferred={}",
                    recovered, sent, unknown, failed, skipped, deferred);
        }
    }

    /**
     * 保留期清理：每天 03:30（配置时区）删终态行。
     *
     * <p>单条 SQL 最多删 {@link #CLEANUP_BATCH_SIZE} 行，必须循环到「删不满一批」为止，
     * 否则积压超过 500 行时每天只清 500 行，表会无限增长。上限 {@link #CLEANUP_MAX_BATCHES}
     * 批是为了不让单次定时任务长时间占着 DB（剩余积压留给第二天继续）。
     */
    @Scheduled(cron = "0 30 3 * * *", zone = "${stellar.mail.zone-id:Asia/Shanghai}")
    public void cleanup() {
        LocalDateTime before = LocalDateTime.now(clock).minusDays(properties.getRetentionDays());
        int total = 0;
        boolean drained = false;
        for (int batch = 0; batch < CLEANUP_MAX_BATCHES; batch++) {
            int deleted = outboxMapper.cleanup(before, CLEANUP_BATCH_SIZE);
            total += deleted;
            if (deleted < CLEANUP_BATCH_SIZE) {
                drained = true;
                break;
            }
        }
        if (total > 0) {
            log.info("邮件 outbox 清理: deleted={}, before={}", total, before);
        }
        if (!drained) {
            // 到达批数上限说明积压仍超过单次上限，剩余留给明天；不打这条日志就看不出「被截断」
            log.warn("邮件 outbox 清理达到批数上限，剩余数据留待下次调度: batches={}, batchSize={}, deleted={}",
                    CLEANUP_MAX_BATCHES, CLEANUP_BATCH_SIZE, total);
        }
    }

    private void renewActiveLeases() {
        for (Claim claim : activeClaims.values()) {
            try {
                LocalDateTime actionNow = LocalDateTime.now(clock);
                LocalDateTime leaseUntil = actionNow.plus(Duration.ofMillis(properties.getLeaseMs()));
                int updated = outboxMapper.renewLease(claim.id(), claim.token(), actionNow, leaseUntil);
                MailMetrics.leaseRenewal(updated > 0);
                if (updated == 0) {
                    log.warn("邮件租约续租被拒绝: outboxId={}", claim.id());
                }
            } catch (Exception e) {
                MailMetrics.leaseRenewalError();
                log.warn("邮件租约续租异常: outboxId={}, error={}",
                        claim.id(), e.getClass().getSimpleName());
            }
        }
    }

    private void markUnknown(Long id, String claimToken, String error, LocalDateTime actionNow) {
        try {
            int updated = outboxMapper.markUnknown(id, claimToken, error, actionNow);
            MailMetrics.deliveryUnknownWrite(updated > 0);
            if (updated == 0) {
                log.warn("邮件投递结果未知且租约已失效，等待恢复: outboxId={}", id);
            }
        } catch (Exception e) {
            MailMetrics.deliveryUnknownWriteError();
            log.warn("邮件 UNKNOWN 状态写入失败，等待租约恢复: outboxId={}, error={}",
                    id, e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void close() {
        leaseRenewer.shutdownNow();
    }

    private record Claim(Long id, String token) {
        Claim(Long id, String token) {
            this.id = id;
            this.token = token;
        }
    }
}
