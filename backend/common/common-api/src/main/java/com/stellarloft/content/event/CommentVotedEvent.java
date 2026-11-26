package com.stellarloft.content.event;

/**
 * 帖子评论被赞同事件（语义与问题评论一致；宿主是帖子。行状态变为赞同才发布：
 * 首次赞同 / 反对 → 赞同切换；取消 / 重复 / 反对方向的一切变化都不发）。
 */
public record CommentVotedEvent(Long commentId, Long postId, String postTitle,
                                Long recipientId, Long actorId) {
}