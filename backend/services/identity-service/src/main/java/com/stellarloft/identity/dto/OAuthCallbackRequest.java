package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 第三方 OAuth 回调交换请求（登录与绑定共用）。
 */
@Schema(description = "第三方 OAuth 回调交换请求")
public record OAuthCallbackRequest(

        @Schema(description = "第三方平台回调返回的一次性授权码")
        @NotBlank(message = "授权码不能为空")
        @Size(max = 256, message = "授权码长度不合法")
        String code,

        @Schema(description = "发起授权时后端签发的一次性防 CSRF state")
        @NotBlank(message = "state 不能为空")
        @Size(max = 128, message = "state 长度不合法")
        String state) {
}
