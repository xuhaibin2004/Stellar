package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/** 151 启用成功：恢复码明文只在此响应出现一次。 */
@Schema(description = "两步验证启用结果")
public record TwoFactorEnableResponse(
        boolean enabled,
        LocalDateTime enabledAt,
        List<String> recoveryCodes,
        int recoveryCodesRemaining) {
}