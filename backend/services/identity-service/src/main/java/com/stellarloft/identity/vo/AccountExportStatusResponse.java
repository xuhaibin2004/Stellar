package com.stellarloft.identity.vo;

import java.time.LocalDateTime;

/** 接口 191：最新导出状态；无任务时除 downloadable=false 外全部为 null。 */
public record AccountExportStatusResponse(
        Long exportId,
        String status,
        Long fileSize,
        String error,
        LocalDateTime createdAt,
        LocalDateTime completedAt,
        boolean downloadable) {
}