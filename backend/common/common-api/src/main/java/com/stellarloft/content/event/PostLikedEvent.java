package com.stellarloft.content.event;

/**
 * 帖子被点赞事件（首次点赞才发布；取消点赞与重复点赞都不发）。
 *
 * <p>载荷只带 id 与文案素材，监听器不反查帖子（避免 content 反向依赖 interaction）。
 *
 * @param postId      帖子 ID
 * @param postTitle   帖子标题快照
 * @param recipientId 接收者 = 帖子作者
 * @param actorId     点赞者
 */
public record PostLikedEvent(Long postId, String postTitle, Long recipientId, Long actorId) {
}