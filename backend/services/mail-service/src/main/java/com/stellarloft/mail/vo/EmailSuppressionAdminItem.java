package com.stellarloft.mail.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 抑制列表管理端条目（196）：邮箱一律脱敏（{@code MailMask.maskEmail}），明文地址不出 Service。
 *
 * <p>id / userId / outboxId 是 Long —— 全局 Jackson 规则序列化为字符串（雪花 ID 精度安全），
 * 前端类型对齐为 string。
 */
@Schema(description = "投递抑制列表条目（仅 ADMIN，脱敏）")
public record EmailSuppressionAdminItem(

        @Schema(description = "抑制行 ID")
        Long id,

        @Schema(description = "脱敏邮箱（a***@mail.com 形状）")
        String maskedEmail,

        @Schema(description = "退信时的收件用户 ID；地址无主为 null")
        Long userId,

        @Schema(description = "抑制原因：BOUNCE_PERMANENT")
        String reason,

        @Schema(description = "触发抑制的 outbox 行 ID（溯源）；无溯源为 null")
        Long outboxId,

        @Schema(description = "写入时间")
        LocalDateTime createdAt
) {
}
