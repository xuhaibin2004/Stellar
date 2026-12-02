package com.stellarloft.governance.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 治理审计状态机：PENDING（短事务）→ 远端动作 → SUCCESS/FAILED（短事务）。
 *
 * <p>远端动作期间不持有数据库连接与行锁；远端成功但本地 SUCCESS 写入失败时保留 PENDING，
 * 由对账任务标记 UNKNOWN 供人工核对。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModerationAuditTemplate {

    private final ModerationLogService moderationLogService;
    private final PlatformTransactionManager transactionManager;

    public <T> T execute(Long operatorId, String action, String targetType, Long targetId,
                         String detail, Supplier<T> remoteAction, Runnable afterSuccess) {
        return doExecute(operatorId, action, targetType, targetId, detail, remoteAction, afterSuccess, null);
    }

    /**
     * 带「结果化终态文案」的变体：PENDING 行先落 {@code pendingDetail}（远端结果未知时的占位），
     * 远端成功后按 {@code finalDetailFn.apply(result)} 生成最终文案，与 SUCCESS 状态同一条 UPDATE 写入；
     * 远端失败时 PENDING/FAILED 行保留 pendingDetail（结果既未发生也无从得知）。
     *
     * <p>适用于审计文案依赖远端结果的动作，如人工调分（nominal 与 applied 可能不同）。
     */
    public <T> T execute(Long operatorId, String action, String targetType, Long targetId,
                         String pendingDetail, Function<T, String> finalDetailFn,
                         Supplier<T> remoteAction, Runnable afterSuccess) {
        return doExecute(operatorId, action, targetType, targetId, pendingDetail, remoteAction, afterSuccess,
                finalDetailFn);
    }

    private <T> T doExecute(Long operatorId, String action, String targetType, Long targetId,
                            String pendingDetail, Supplier<T> remoteAction, Runnable afterSuccess,
                            Function<T, String> finalDetailFn) {
        Long auditId = newTransaction().execute(status ->
                moderationLogService.begin(operatorId, action, targetType, targetId, pendingDetail));
        boolean remoteSucceeded = false;
        try {
            T result = remoteAction.get();
            remoteSucceeded = true;
            newTransaction().executeWithoutResult(status -> {
                if (finalDetailFn != null) {
                    moderationLogService.markSuccess(auditId, finalDetailFn.apply(result));
                } else {
                    moderationLogService.markSuccess(auditId);
                }
                if (afterSuccess != null) {
                    afterSuccess.run();
                }
            });
            return result;
        } catch (RuntimeException e) {
            if (remoteSucceeded) {
                // 远端已成功但本地 SUCCESS/通知写入失败：保留 PENDING，交由对账任务标记 UNKNOWN 人工核对。
                log.error("治理远端动作成功但审计完成失败，保留 PENDING 待对账: auditId={}, action={}, err={}",
                        auditId, action, e.getMessage());
            } else {
                log.warn("治理远端动作失败，审计标记 FAILED: auditId={}, action={}, err={}",
                        auditId, action, e.getMessage());
                newTransaction().executeWithoutResult(status ->
                        moderationLogService.markFailed(auditId, e.getMessage()));
            }
            throw e;
        }
    }

    private TransactionTemplate newTransaction() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }
}
