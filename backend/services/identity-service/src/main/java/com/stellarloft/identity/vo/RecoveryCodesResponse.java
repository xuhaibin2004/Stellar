package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 153 重生成恢复码：旧未使用码全部失效。 */
@Schema(description = "重生成恢复码结果")
public record RecoveryCodesResponse(
        @Schema(description = "恢复码明文（仅此一次）") List<String> recoveryCodes,
        @Schema(description = "剩余未使用数量") int recoveryCodesRemaining) {
}