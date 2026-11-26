package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "通知摘要详情（含分组快照）")
public record NotificationDigestDetailResponse(
        Long id,
        String frequency,
        LocalDateTime periodStart,
        LocalDateTime periodEnd,
        int notificationCount,
        int actorCount,
        int groupCount,
        LocalDateTime createdAt,
        @Schema(description = "分组快照：数量降序，同数量按分组固定顺序")
        List<NotificationDigestItemResponse> items) {
}