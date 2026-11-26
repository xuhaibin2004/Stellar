package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 关注 / 取消关注结果：返回操作后的状态与被关注者的最新粉丝数。
 */
@Schema(description = "关注结果")
public record FollowResultResponse(

        @Schema(description = "当前是否已关注")
        Boolean followed,

        @Schema(description = "被关注者的最新粉丝数")
        Integer followerCount
) {
}