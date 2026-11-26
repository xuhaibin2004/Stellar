package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 第三方 OAuth 登录平台开关状态 */
@Schema(description = "第三方 OAuth 登录平台状态")
public record OAuthProviderStatusResponse(

        @Schema(description = "平台标识（如 GITHUB）", example = "GITHUB")
        String provider,

        @Schema(description = "当前服务端是否已启用该平台登录")
        boolean enabled) {
}
