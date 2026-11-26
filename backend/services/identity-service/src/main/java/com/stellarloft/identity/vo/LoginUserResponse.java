package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 登录/刷新成功后的用户摘要。
 */
@Schema(description = "登录用户摘要")
public record LoginUserResponse(

        @Schema(description = "用户 ID（字符串形式）")
        Long id,

        @Schema(description = "用户名")
        String username,

        @Schema(description = "昵称")
        String nickname,

        @Schema(description = "头像相对路径", nullable = true)
        String avatarUrl,

        @Schema(description = "角色：USER / MODERATOR / ADMIN")
        String role,

        @Schema(description = "技术栈标签")
        List<String> techTags
) {
}