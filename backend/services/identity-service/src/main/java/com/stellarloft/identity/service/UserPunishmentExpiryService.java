package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.config.PunishmentExpiryProperties;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.UserProjectionChangedEvent;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.outbox.AccountNoticeOutbox;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.notification.api.NotificationEventTypes;
import io.micrometer.core.instrument.Metrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 到期解封 / 解禁：独立写事务，确保 GET 读路径不会在只读连接池上执行 UPDATE。
 *
 * <p><b>并发单赢家闸门</b>：解除动作一律是「带到期条件的原子 UPDATE」——
 * {@code WHERE ... AND <到期时间> <= now}。只有影响行数为 1 的那一次调用才继续写审计、
 * 发通知、发邮件、清缓存。这样无论并发来自定时任务、多实例副本还是用户请求的惰性触发，
 * 都不可能重复审计或重复通知；影响行数为 0 说明「已被别人解除」或「管理员刚好续期/停用」，
 * 此时必须原样返回 false，由调用方重读最新状态——绝不能在这里假定已恢复。
 *
 * <p><b>状态互斥</b>：解封时一并清空 {@code muted_until}（防御历史脏数据：早期
 * {@code mute()} 未拦截封禁用户，可能留下「封禁中且禁言中」的双处罚叠加）。
 * 解禁则只认 {@code status = 'ACTIVE'} 的行，绝不碰封禁中的用户。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserPunishmentExpiryService {

    /** 指标名：成功解除计数（按 type=ban|mute 分标签） */
    public static final String METRIC_EXPIRED = "stellar.punishment.expiry.count";

    /** 指标名：单条处理失败计数（按 type=ban|mute 分标签） */
    public static final String METRIC_ERRORS = "stellar.punishment.expiry.errors";

    /** 解封时的账号安全邮件类型（与 mail-service 的 noticeType 分支同字面量） */
    public static final String NOTICE_ACCOUNT_UNBANNED = NotificationEventTypes.ACCOUNT_UNBANNED;

    private static final String DETAIL_UNBAN = "封禁到期自动解除";
    private static final String DETAIL_UNMUTE = "禁言到期自动解除";

    private final UserMapper userMapper;
    private final UserSnapshotCache userSnapshotCache;
    private final AuditRecorder auditRecorder;
    private final ApplicationEventPublisher eventPublisher;
    private final AccountNoticeOutbox accountNoticeOutbox;
    private final PunishmentExpiryProperties properties;
    private final Clock clock;

    /**
     * 解除已到期的临时封禁。
     *
     * @return true 表示本次调用是唯一的赢家（数据库已从 BANNED 恢复为 ACTIVE）；
     *         false 表示未到期、永久封禁、已被他人解除、或已被改为 DISABLED / 续期封禁
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expireBanIfNeeded(Long userId) {
        if (userId == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int updated = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .eq(User::getStatus, User.STATUS_BANNED)
                .isNotNull(User::getBannedUntil)
                .le(User::getBannedUntil, now)
                .set(User::getStatus, User.STATUS_ACTIVE)
                .set(User::getBannedUntil, null)
                .set(User::getMutedUntil, null)
                .set(User::getPunishReason, null));
        if (updated == 0) {
            return false;
        }
        recordAudit(ModerationAction.USER_AUTO_UNBAN, userId, DETAIL_UNBAN);
        publishLifted(userId, true, now);
        // 自动解封同样要刷新 content 的可见性投影：到期用户的内容必须立刻重新可见
        User restored = userMapper.selectById(userId);
        if (restored != null) {
            eventPublisher.publishEvent(new UserProjectionChangedEvent(restored));
        }
        if (properties.isUnbanEmailEnabled()) {
            // 与状态恢复同事务写 Outbox：邮件投递失败由 dispatcher 重试，不会让解封回滚
            accountNoticeOutbox.append(userId, NOTICE_ACCOUNT_UNBANNED, now);
        }
        // 状态从 BANNED 变 ACTIVE 会改变 brief / level / 用户名索引，必须提交后驱逐
        userSnapshotCache.evictAfterCommit(userId);
        userSnapshotCache.evictUsernameIndexAfterCommit();
        Metrics.counter(METRIC_EXPIRED, "type", "ban").increment();
        log.info("到期封禁自动解除: userId={}", userId);
        return true;
    }

    /**
     * 解除已到期的临时禁言。
     *
     * @return true 表示本次调用是唯一的赢家（{@code muted_until} 已清空）；
     *         false 表示未到期、本就没有禁言、或已被改为封禁 / 续期禁言
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expireMuteIfNeeded(Long userId) {
        if (userId == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int updated = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .eq(User::getStatus, User.STATUS_ACTIVE)
                .isNotNull(User::getMutedUntil)
                .le(User::getMutedUntil, now)
                .set(User::getMutedUntil, null)
                .set(User::getPunishReason, null));
        if (updated == 0) {
            return false;
        }
        recordAudit(ModerationAction.USER_AUTO_UNMUTE, userId, DETAIL_UNMUTE);
        publishLifted(userId, false, now);
        // 禁言状态不进 UserBrief / 声望等级 / 用户名索引，无需驱逐画像缓存（刻意的零开销）
        Metrics.counter(METRIC_EXPIRED, "type", "mute").increment();
        log.info("到期禁言自动解除: userId={}", userId);
        return true;
    }

    private void recordAudit(String action, Long userId, String detail) {
        if (!properties.isAuditEnabled()) {
            return;
        }
        // 系统操作人用约定的 0：t_moderation_log.operator_id 是 NOT NULL 且无外键，
        // 后台展示层把它渲染成「系统自动」，可零 DDL 区分人工解除与自动解除
        auditRecorder.record(properties.getSystemOperatorId(), action, ReportTargetType.USER, userId, detail);
    }

    private void publishLifted(Long userId, boolean unban, LocalDateTime liftedAt) {
        if (!properties.isNotifyEnabled()) {
            return;
        }
        // 交给 NotificationEventForwarder 在同一事务内写 NOTIFICATION_EVENT Outbox：
        // 保持 identity 侧「通知出口唯一」，消费端由 InboxGuard 按 event_id 幂等
        eventPublisher.publishEvent(new AccountPunishmentLiftedEvent(userId, unban, true, liftedAt));
    }
}
