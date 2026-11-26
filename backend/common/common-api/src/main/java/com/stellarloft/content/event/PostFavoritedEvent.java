package com.stellarloft.content.event;

/**
 * 帖子被收藏事件（首次收藏才发布；取消收藏与重复收藏都不发）。
 *
 * @param postId      帖子 ID
 * @param postTitle   帖子标题快照
 * @param recipientId 接收者 = 帖子作者
 * @param actorId     收藏者
 */
public record PostFavoritedEvent(Long postId, String postTitle, Long recipientId, Long actorId) {
}