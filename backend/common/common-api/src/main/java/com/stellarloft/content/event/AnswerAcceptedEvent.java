package com.stellarloft.content.event;

/**
 * 采纳了某个回答（业务事务提交后异步转成 ACCEPT_ANSWER 通知）。
 *
 * @param questionId    问题 ID
 * @param questionTitle 问题标题快照
 * @param answerId      被采纳的回答 ID
 * @param actorId       操作者（提问者）
 * @param recipientId   被采纳回答的作者
 */
public record AnswerAcceptedEvent(
        Long questionId,
        String questionTitle,
        Long answerId,
        Long actorId,
        Long recipientId
) {
}