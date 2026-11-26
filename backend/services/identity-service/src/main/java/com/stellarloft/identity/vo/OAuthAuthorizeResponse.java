package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** OAuth 授权地址响应（前端据此跳转至第三方授权页） */
@Schema(description = "第三方 OAuth 授权地址响应")
public record OAuthAuthorizeResponse(

        @Schema(description = "平台标识（如 GITHUB）", example = "GITHUB")
        String provider,

        @Schema(description = "完整第三方授权页 URL（含 client_id / redirect_uri / scope / state / PKCE）")
        String authorizeUrl,

        @Schema(description = "一次性防 CSRF state（用于回调校验）")
        String state,

        @Schema(description = "state 有效期（秒）", example = "300")
        int expiresIn) {
}
