package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 当前用户对某帖的互动状态（游客两个布尔恒为 false）。
 *
 * <p>单独提供此接口的原因：详情页需要「是否已赞/已藏 + 两个计数」，
 * 若把它塞进帖子详情，就会让 content 反向依赖 interaction，违反单向依赖原则。
 */
@Schema(description = "帖子互动状态")
public record InteractionStateResponse(

        @Schema(description = "当前用户是否已点赞（游客为 false）")
        boolean liked,

        @Schema(description = "当前用户是否已收藏（游客为 false）")
        boolean favorited,

        @Schema(description = "点赞总数")
        int likeCount,

        @Schema(description = "收藏总数")
        int favoriteCount
) {
}