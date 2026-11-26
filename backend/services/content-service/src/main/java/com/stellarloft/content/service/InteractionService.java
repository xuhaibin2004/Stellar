package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.FavoriteToggleResponse;
import com.stellarloft.content.vo.InteractionStateResponse;
import com.stellarloft.content.vo.LikeToggleResponse;
import com.stellarloft.common.api.BizException;

/**
 * 互动服务：点赞 / 收藏 / 我的收藏。
 *
 * <p>幂等约定：重复点赞、重复收藏、重复取消都返回成功，且不重复计数。
 * 计数与记录插入/删除在同一事务内；热度分由 content 的原子 SQL 一并维护。
 */
public interface InteractionService {

    /** 点赞（幂等）：首次点赞才 +1 并给作者加获赞数、发通知 */
    LikeToggleResponse like(Long postId, Long userId);

    /** 取消点赞（幂等）：确实存在记录才 -1 */
    LikeToggleResponse unlike(Long postId, Long userId);

    /** 收藏（幂等）：首次收藏才 +1 并发通知；不影响作者获赞数 */
    FavoriteToggleResponse favorite(Long postId, Long userId);

    /** 取消收藏（幂等） */
    FavoriteToggleResponse unfavorite(Long postId, Long userId);

    /**
     * 当前用户对帖子的互动状态（游客 userId 为 null，两布尔为 false）。
     *
     * @throws com.stellarloft.common.api.BizException 帖子不存在/草稿/已删除 → 20004
     */
    InteractionStateResponse state(Long postId, Long userId);

    /** 我的收藏（收藏时间倒序，只含仍公开可见的帖子） */
    PageResult<PostListItemResponse> pageMyFavorites(Long userId, int page, int pageSize);
}
