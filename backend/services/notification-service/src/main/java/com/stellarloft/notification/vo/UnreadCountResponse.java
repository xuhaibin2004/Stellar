package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 未读数（通知 / 私信共用同一响应形状）。
 */
@Schema(description = "未读数")
public record UnreadCountResponse(

        @Schema(description = "未读条数")
        int count
) {
}
