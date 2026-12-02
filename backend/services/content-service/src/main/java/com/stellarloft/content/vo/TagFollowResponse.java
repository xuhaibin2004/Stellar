package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 关注 / 取关标签的结果（标签关注轮次 V52 新增）。
 *
 * <p>与 identity 的 {@code FollowResultResponse} 同构：只回显「这次操作之后」的状态与计数，
 * 前端不必再拉一次详情。两个接口都是幂等的，重复调用返回同样的 {@code following}。
 */
@Schema(description = "标签关注结果")
public record TagFollowResponse(

        @Schema(description = "标签 ID（字符串形式）")
        Long tagId,

        @Schema(description = "操作后是否已关注（关注恒为 true，取关恒为 false）")
        Boolean following,

        @Schema(description = "操作后的关注人数；标签已不存在时为 0")
        Integer followerCount
) {
}
