package com.stellarloft.common.cache;

import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 缓存失效的提交后执行工具。
 *
 * <p>写事务未提交时驱逐缓存，读请求可能在提交前用旧数据回填，形成“刚删又命中旧值”的竞态。
 * 因此事务内注册 {@link TransactionSynchronization#afterCommit()}，无事务时立即执行。
 * 缓存本身 fail-open，失效失败只影响新鲜度，不能把业务写操作打成 500。
 */
@Slf4j
final class CacheInvalidation {

    private CacheInvalidation() {
    }

    static void afterCommit(Runnable action) {
        if (action == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runSafely(action);
                }
            });
            return;
        }
        runSafely(action);
    }

    private static void runSafely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("缓存失效执行失败，按 TTL 兜底: {}", e.toString());
        }
    }
}
