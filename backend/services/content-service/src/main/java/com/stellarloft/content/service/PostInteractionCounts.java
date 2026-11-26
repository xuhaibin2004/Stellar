package com.stellarloft.content.service;

/**
 * 帖子的互动计数快照（点赞 / 收藏）。
 *
 * <p>互动域需要「操作后回显计数」，但计数列属于 content 的 t_post，
 * 因此由 content 提供只读方法，避免互动域直接读帖子表。
 */
public record PostInteractionCounts(int likeCount, int favoriteCount) {
}