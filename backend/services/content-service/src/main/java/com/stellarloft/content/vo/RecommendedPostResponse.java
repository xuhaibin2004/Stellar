package com.stellarloft.content.vo;

import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.domain.service.RecommendationReasonType;

/**
 * 推荐流单条响应（接口 128）。
 *
 * @param post       复用既有帖子列表 DTO（前端 PostListItem 类型不用改）
 * @param reasonType 理由类型的 wire 值（RecommendationReasonType 的 name()，大写）
 * @param reasonText 中文理由文案（如「你关注的「Alice」发布了这篇」）
 */
public record RecommendedPostResponse(
        PostListItemResponse post,
        String reasonType,
        String reasonText) {
}
