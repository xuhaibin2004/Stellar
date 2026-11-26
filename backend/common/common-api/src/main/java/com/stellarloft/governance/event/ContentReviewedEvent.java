package com.stellarloft.governance.event;

/**
 * 内容审核结果事件（审核通过 / 驳回）。
 * 事务提交后由通知监听器消费：作者收到 CONTENT_REVIEWED；
 * 每次审核都是独立事件，通知不去重。跳转按 postId / questionId / answerId 单一目标字段。
 */
public record ContentReviewedEvent(
        String targetType,
        Long targetId,
        Long authorId,
        String title,
        boolean approved,
        String note,
        Long postId,
        Long questionId,
        Long answerId
) {
}