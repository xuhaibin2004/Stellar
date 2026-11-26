package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import com.stellarloft.identity.api.UserBrief;

/**
 * 帖子作者摘要（内容域对外结构，来自 user 模块 UserBrief 映射）。
 * 不含 email / phone / status 等敏感字段。
 */
@Schema(description = "帖子作者摘要")
public record PostAuthorResponse(

        @Schema(description = "用户 ID（字符串形式）")
        Long id,

        @Schema(description = "用户名")
        String username,

        @Schema(description = "昵称")
        String nickname,

        @Schema(description = "头像相对路径", nullable = true)
        String avatarUrl,

        @Schema(description = "角色")
        String role
) {
}
