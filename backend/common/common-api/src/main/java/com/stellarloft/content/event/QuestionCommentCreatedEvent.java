package com.stellarloft.content.event;

/**
 * 跨模块只读事件：问题下产生了评论 / 回复。
 *
 * <p>放在 {@code qa.comment.event} 而不是 service，是为了让生产方（qa.comment）与
 * 消费方（notification）都只依赖这个 record——notification 不反向依赖问题评论 Service。
 *
 * <p>事件在内容业务事务内发布，监听器用 AFTER_COMMIT；业务回滚不会产生幽灵通知。
 * 事件只带 ID 与文案素材，绝不带正文。
 *
 * @param recipientId 本次通知的主接收者：顶级评论 → 提问者；回复 → 父评论作者
 * @param reply       true 表示回复（REPLY_QUESTION_COMMENT），false 表示评论问题（COMMENT_QUESTION）
 */
public record QuestionCommentCreatedEvent(
        Long questionId,
        String questionTitle,
        Long recipientId,
        Long actorId,
        Long commentId,
        boolean reply
) {
}