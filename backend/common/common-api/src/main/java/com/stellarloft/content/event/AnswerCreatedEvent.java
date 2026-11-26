package com.stellarloft.content.event;

/**
 * 回答了某个问题（业务事务提交后异步转成 ANSWER_QUESTION 通知）。
 *
 * <p>载荷只带 id 与文案素材：监听器不反查问题，避免在通知线程里再读业务表。
 *
 * @param questionId    问题 ID
 * @param questionTitle 问题标题快照（通知文案用）
 * @param answerId      回答 ID（通知跳转定位用）
 * @param actorId       回答者
 * @param recipientId   提问者（接收者）
 */
public record AnswerCreatedEvent(
        Long questionId,
        String questionTitle,
        Long answerId,
        Long actorId,
        Long recipientId
) {
}