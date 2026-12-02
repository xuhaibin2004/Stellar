package com.stellarloft.common.lexicon;

import lombok.extern.slf4j.Slf4j;

/**
 * 无 Redis 时的广播器：什么都不做。
 *
 * <p>只用于 {@code stellar.redis.enabled=false} 的场景。此时全站靠
 * {@code sensitive-lexicon.sync-interval-ms}（默认 30s）的周期版本对账收敛，
 * 不需要也不应该有任何跨实例通道。
 */
@Slf4j
public class NoopSensitiveWordSyncPublisher implements SensitiveWordSyncPublisher {

    @Override
    public void publishReloadSignal(long version, String reason) {
        // 刻意只在 debug 打一行：Redis 关闭是受支持的正常形态，不该刷 WARN
        log.debug("Redis 未启用，跳过词库广播: version={}, reason={}", version, reason);
    }
}
