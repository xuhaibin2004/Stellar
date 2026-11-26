package com.stellarloft.identity.config;

import com.stellarloft.moderation.api.SystemOperator;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 到期自动解封 / 解禁配置（{@code stellar.punishment-expiry}）。
 *
 * <p>三条独立开关，便于分环境灰度：
 * <ul>
 *   <li>{@code enabled}：整个清扫任务的总闸，false 时只剩惰性解除；</li>
 *   <li>{@code audit-enabled}：是否写 {@code USER_AUTO_UNBAN} / {@code USER_AUTO_UNMUTE} 审计；</li>
 *   <li>{@code notify-enabled}：是否发站内通知；</li>
 *   <li>{@code unban-email-enabled}：解封时是否额外发账号安全邮件（解禁永远不发邮件）。</li>
 * </ul>
 *
 * <p>{@code fixed-delay-ms} 刻意<b>不</b>落字段：它只被 {@code @Scheduled} 的占位符读取，
 * 若同时在属性类里持有同名字段就会出现「两份真相」——改了 yml 但任务仍用旧值。
 *
 * <p>配置错误必须早暴露：非法值直接启动失败，不允许静默降级成「不限批次」或「不续租」。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.punishment-expiry")
public class PunishmentExpiryProperties {

    /** 清扫任务总闸 */
    private boolean enabled = true;

    /** 单批扫描行数（游标推进，不是 OFFSET） */
    private int batchSize = 500;

    /** 单次任务最多处理多少批；触顶打 WARN 并把剩余留给下次调度 */
    private int maxBatches = 20;

    /** Redis 租约 TTL；必须明显大于单次任务耗时，否则会在跑完前丢锁 */
    private Duration lockTtl = Duration.ofMinutes(2);

    /** 是否写治理审计（t_moderation_log） */
    private boolean auditEnabled = true;

    /** 是否发站内通知 */
    private boolean notifyEnabled = true;

    /** 解封时是否发账号安全邮件（封禁期间用户无法登录看站内信，邮件是唯一触达渠道） */
    private boolean unbanEmailEnabled = true;

    /**
     * 系统操作人虚拟 ID。{@code t_moderation_log.operator_id} 是 {@code BIGINT NOT NULL} 且无外键，
     * 用 0 表示「系统自动」可零 DDL 迁移；后台展示层会把它渲染成「系统自动」。
     *
     * <p>默认值直接引用契约常量 {@link SystemOperator#ID}，避免两边各写一个 0。
     */
    private long systemOperatorId = SystemOperator.ID;

    @PostConstruct
    void validate() {
        if (batchSize < 1) {
            throw new IllegalStateException("stellar.punishment-expiry.batch-size 不能小于 1");
        }
        if (maxBatches < 1) {
            throw new IllegalStateException("stellar.punishment-expiry.max-batches 不能小于 1");
        }
        if (lockTtl == null || lockTtl.isZero() || lockTtl.isNegative()) {
            throw new IllegalStateException("stellar.punishment-expiry.lock-ttl 必须为正数");
        }
        if (systemOperatorId < 0) {
            throw new IllegalStateException("stellar.punishment-expiry.system-operator-id 不能为负数");
        }
    }
}
