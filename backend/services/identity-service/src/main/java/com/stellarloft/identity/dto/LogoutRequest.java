package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "登出请求")
public record LogoutRequest(

        @Schema(description = "要吊销的 refreshToken")
        @NotBlank(message = "refreshToken 不能为空")
        String refreshToken
) {
}