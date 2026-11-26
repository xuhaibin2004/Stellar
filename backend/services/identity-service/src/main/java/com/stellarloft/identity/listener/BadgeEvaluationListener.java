package com.stellarloft.identity.listener;

import com.stellarloft.identity.service.BadgeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * 徽章异步评估监听器（PERF-01）：
 *
 * <p>将多条耗时 DB 查重与徽章插入彻底移出 {@code t_user} 行锁与主写事务，
 * 并按 {@code userId} 对同用户的并发事件做在途合并（若在评估期间再次产生变更，当前轮结束会自动补跑一轮）。
 */
@Slf4j
@Component
public class BadgeEvaluationListener {

    private final BadgeService badgeService;
    private final Executor badgeExecutor;
    private final Set<Long> pendingUsers = ConcurrentHashMap.newKeySet();
    private final Set<Long> activeUsers = ConcurrentHashMap.newKeySet();

    public BadgeEvaluationListener(BadgeService badgeService,
                                   @Qualifier("badgeExecutor") Executor badgeExecutor) {
        this.badgeService = badgeService;
        this.badgeExecutor = badgeExecutor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onEvaluationRequested(BadgeEvaluationEvent event) {
        if (event == null || event.userId() == null) {
            return;
        }
        Long userId = event.userId();
        pendingUsers.add(userId);
        scheduleIfIdle(userId);
    }

    private void scheduleIfIdle(Long userId) {
        if (activeUsers.add(userId)) {
            try {
                badgeExecutor.execute(() -> drain(userId));
            } catch (RuntimeException e) {
                activeUsers.remove(userId);
                throw e;
            }
        }
    }

    private void drain(Long userId) {
        try {
            while (pendingUsers.remove(userId)) {
                try {
                    badgeService.evaluate(userId);
                } catch (Exception e) {
                    log.warn("异步徽章评估失败: userId={}, reason={}", userId, e.getMessage());
                }
            }
        } finally {
            activeUsers.remove(userId);
            if (pendingUsers.contains(userId)) {
                scheduleIfIdle(userId);
            }
        }
    }
}
