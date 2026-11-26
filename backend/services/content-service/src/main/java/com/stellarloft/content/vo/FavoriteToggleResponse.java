package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 收藏 / 取消收藏的结果（字段名与点赞不同，故与 LikeToggleResponse 分开定义）。
 */
@Schema(description = "收藏结果")
public record FavoriteToggleResponse(

        @Schema(description = "操作后的收藏状态")
        boolean favorited,

        @Schema(description = "操作后的收藏总数")
        int favoriteCount
) {
}