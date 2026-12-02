package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.RecommendedPostResponse;
import com.stellarloft.content.vo.RelatedPostResponse;

import java.util.List;

/**
 * 推荐服务：首页推荐流（需登录）与帖子详情相关推荐（游客）。
 *
 * <p>读时打分（互动 × 时间衰减 + 关注 / 兴趣信号），不落地分数、无后台任务；
 * 分页在候选池（≤300）内完成，详见 backend/README「推荐关键口径」。
 */
public interface RecommendationService {

    /** 推荐帖子流：viewerId 为 null 时抛 10003（Security 层已先拦，这里是第二道）。 */
    PageResult<RecommendedPostResponse> recommendedPosts(Long viewerId, int page, int pageSize);

    /** 相关推荐（游客）：源帖不存在 / 非 PUBLISHED 时抛 20004；无候选返回空列表。 */
    default List<RelatedPostResponse> relatedPosts(Long postId, int limit) {
        return relatedPosts(postId, limit, null);
    }

    /** 相关推荐：{@code viewerId} 非空时过滤双向拉黑关系；源帖不可用时抛 20004。 */
    List<RelatedPostResponse> relatedPosts(Long postId, int limit, Long viewerId);
}
