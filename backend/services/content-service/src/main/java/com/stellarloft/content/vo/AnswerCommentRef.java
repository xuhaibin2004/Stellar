package com.stellarloft.content.vo;

/**
 * 回答评论对外摘要：举报快照 / 后台治理用，不暴露完整正文。
 *
 * @param questionId 回答所属问题 ID；回答行不存在（孤儿评论）时为 null
 * @param summary    正文前 80 字
 */
public record AnswerCommentRef(Long id, Long answerId, Long questionId, Long authorId, String summary) {
}