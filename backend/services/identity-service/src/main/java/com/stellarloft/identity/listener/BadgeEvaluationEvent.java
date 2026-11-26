package com.stellarloft.identity.listener;

/**
 * 进程内徽章异步评估事件：在 {@code t_user} 计数或声望变更后发布，
 * 由 {@link BadgeEvaluationListener} 在事务提交后合并、异步检查并授予徽章。
 */
public record BadgeEvaluationEvent(Long userId) {
}
