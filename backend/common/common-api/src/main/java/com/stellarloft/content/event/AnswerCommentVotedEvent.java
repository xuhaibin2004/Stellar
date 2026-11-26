package com.stellarloft.content.event;

/**
 * 回答评论被赞同事件（行状态变为赞同才发布：首次赞同 / 反对 → 赞同切换；
 * 取消 / 重复 / 反对方向的一切变化都不发）。
 */
public record AnswerCommentVotedEvent(Long commentId, Long answerId, Long questionId, String questionTitle,
                                      Long recipientId, Long actorId) {
}