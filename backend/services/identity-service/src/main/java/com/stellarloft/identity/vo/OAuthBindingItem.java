package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/** 当前用户已绑定的第三方 OAuth 账号展示项（不含敏感凭证） */
@Schema(description = "第三方 OAuth 绑定项")
public record OAuthBindingItem(

        @Schema(description = "平台标识（如 GITHUB）", example = "GITHUB")
        String provider,

        @Schema(description = "第三方平台用户名 / login", nullable = true)
        String providerUsername,

        @Schema(description = "第三方平台头像 URL", nullable = true)
        String providerAvatarUrl,

        @Schema(description = "首次绑定时间")
        LocalDateTime boundAt) {
}
