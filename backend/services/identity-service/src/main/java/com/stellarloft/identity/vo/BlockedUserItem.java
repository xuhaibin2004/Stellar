package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 已屏蔽用户列表项：只含公开字段，不含 email / phone / status。
 */
@Schema(description = "已屏蔽用户项")
public record BlockedUserItem(

        @Schema(description = "被拉黑用户 ID（字符串形式）")
        Long id,

        @Schema(description = "昵称")
        String nickname,

        @Schema(description = "头像相对路径", nullable = true)
        String avatarUrl,

        @Schema(description = "简介", nullable = true)
        String bio,

        @Schema(description = "拉黑时间")
        LocalDateTime blockedAt
) {
}