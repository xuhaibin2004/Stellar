package com.stellarloft.common.lexicon;

/**
 * 词库变更广播器：事务提交后通知全站其它实例「版本号前进了」。
 *
 * <p><b>载荷纪律</b>：只发版本号与原因，<b>绝不含词条</b>。Redis 的消息体对订阅方、
 * 慢查询日志、监控探针都是可见的，而「敏感词绝不外泄」是硬红线。
 *
 * <p><b>失败纪律</b>：实现必须吞掉传输层异常（限频 WARN）。数据库提交早已成功，
 * 广播失败不能让管理员看到 500——消费端还有周期对账兜底，最终一致。
 */
public interface SensitiveWordSyncPublisher {

    /**
     * 广播一次重载信号。
     *
     * @param version 提交后的新版本号
     * @param reason  变更原因（动作名，如 {@code SENSITIVE_WORD_CREATE}；仅观测用）
     */
    void publishReloadSignal(long version, String reason);
}
