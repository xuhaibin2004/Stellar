package com.stellarloft.moderation.api;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 词库变更广播信号（Redis Pub/Sub 频道 {@link SensitiveWordConstants#REDIS_SYNC_CHANNEL} 的消息体）。
 *
 * <p><b>三个分量，一个都不能多</b>：只有版本号、发布时间、变更原因。
 * 词条原文、分类、操作人<b>绝不</b>出现在这里——Redis 的消息体对订阅方、慢查询日志、
 * 监控探针都是可见的，而「敏感词绝不外泄」是硬红线。消费端收到信号后自己回源
 * {@code /internal/sensitive-words/snapshot} 拉全量规则（走内网 + {@code X-Internal-Token}）。
 *
 * <p>{@code reason} 只放动作名或触发源（{@code SENSITIVE_WORD_CREATE} / {@code pubsub} /
 * {@code poll} / {@code startup}），用于观测排查，不放任何用户输入。
 *
 * @param version     广播时的词库版本号；消费端据此判断是否需要回源
 * @param publishedAt 发布时间（ISO-8601 本地时间字符串，仅观测用，不参与任何判定）
 * @param reason      变更原因（动作名或触发源）
 */
public record SensitiveWordSyncSignal(long version, String publishedAt, String reason) {

    public SensitiveWordSyncSignal {
        reason = reason == null ? "" : reason;
    }

    /** 以「当前时间」作为发布时间构造信号 */
    public static SensitiveWordSyncSignal now(long version, String reason) {
        return new SensitiveWordSyncSignal(version,
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), reason);
    }
}
