package com.stellarloft.identity.dto;

import jakarta.validation.constraints.NotBlank;

/** 接口 189：公开确认请求，token 是唯一凭证。 */
public record AccountDeletionConfirmRequest(
        @NotBlank(message = "token 不能为空")
        String token) {
}