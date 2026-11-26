package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 粉丝 / 关注列表项：用户展示信息 + 关注时间。
 * 不含 email / phone / status 等敏感字段。
 */
@Schema(description = "粉丝 / 关注列表项")
public record FollowUserResponse(

        @Schema(description = "用户 ID（字符串形式）")
        Long id,

        @Schema(description = "用户名")
        String username,

        @Schema(description = "昵称")
        String nickname,

        @Schema(description = "头像相对路径", nullable = true)
        String avatarUrl,

        @Schema(description = "个人简介", nullable = true)
        String bio,

        @Schema(description = "关注时间")
        LocalDateTime followedAt
) {
}