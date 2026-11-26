package com.stellarloft.content.vo;

/**
 * 评论的对外摘要（举报快照与后台治理共用）。
 *
 * <p>评论是纯文本，summary 取前 80 字；postId 作为举报的 context_id 与通知跳转目标。
 * 不暴露被回复者等展示层细节。
 */
public record CommentRef(Long id, Long postId, Long authorId, String summary) {
}