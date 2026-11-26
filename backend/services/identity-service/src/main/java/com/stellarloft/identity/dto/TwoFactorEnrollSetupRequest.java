package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * 198 强制两步验证注册种子请求：挑战令牌（scope=2fa）是唯一凭证，
 * 公开端点不认 Authorization 头（镜像 149）。
 */
@Schema(description = "强制两步验证注册种子请求")
public record TwoFactorEnrollSetupRequest(
        @NotBlank(message = "挑战令牌不能为空")
        String challengeToken) {
}