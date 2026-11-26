package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 点赞 / 取消点赞的结果。
 *
 * <p>与 FavoriteToggleResponse 分成两个 record，是为了让 JSON 字段名严格符合契约
 * （点赞返回 liked / likeCount，收藏返回 favorited / favoriteCount），
 * 而不是用一个含 4 个字段、每次多返回两个无意义字段的公共结构。
 */
@Schema(description = "点赞结果")
public record LikeToggleResponse(

        @Schema(description = "操作后的点赞状态")
        boolean liked,

        @Schema(description = "操作后的点赞总数")
        int likeCount
) {
}