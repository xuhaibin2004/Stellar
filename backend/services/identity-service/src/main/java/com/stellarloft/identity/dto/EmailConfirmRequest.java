package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 144 确认邮箱验证 / 换绑。 */
@Schema(description = "邮箱确认请求")
public record EmailConfirmRequest(
        @Schema(description = "邮件链接里的一次性令牌")
        @NotBlank(message = "令牌不能为空")
        @Size(max = 128, message = "令牌不能超过 128 个字符")
        String token) {
}