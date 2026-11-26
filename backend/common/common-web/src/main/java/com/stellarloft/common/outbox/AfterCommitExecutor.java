package com.stellarloft.common.outbox;

import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 提交后执行外部副作用（邮件 / SSE）。失败只记 WARN，不影响已提交的业务结果。
 */
@Slf4j
public final class AfterCommitExecutor {

    private AfterCommitExecutor() {
    }

    public static void run(String label, Runnable action) {
        if (action == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runSafely(label, action);
                }
            });
            return;
        }
        runSafely(label, action);
    }

    private static void runSafely(String label, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("提交后副作用执行失败: {}: {}", label, e.toString());
        }
    }
}
