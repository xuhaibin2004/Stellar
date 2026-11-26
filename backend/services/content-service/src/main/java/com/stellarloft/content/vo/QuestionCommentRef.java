package com.stellarloft.content.vo;

/**
 * 问题评论对外摘要：举报快照 / 后台治理用，不暴露完整正文。
 *
 * @param questionId 评论所属问题 ID；评论行自带宿主 ID，恒非空（问题已删时仍指向原 ID）
 * @param summary    正文前 80 字
 */
public record QuestionCommentRef(Long id, Long questionId, Long authorId, String summary) {
}