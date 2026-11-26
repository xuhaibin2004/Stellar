package com.stellarloft.content.vo;

/**
 * 回答的对外摘要（举报快照与后台治理共用）。
 *
 * <p>summary 是正文前 80 字（举报快照口径），不暴露完整正文；
 * status 让 moderation 能区分「公开态删除」与「隐藏态删除」的不同计数口径。
 *
 * @param questionId 父问题 ID（举报的 context_id、通知跳转用）
 */
public record AnswerRef(Long id, Long questionId, Long authorId, String summary, String status) {
}