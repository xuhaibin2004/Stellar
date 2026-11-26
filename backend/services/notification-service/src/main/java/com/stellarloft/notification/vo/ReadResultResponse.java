package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 标记已读的结果（单条已读 / 全部已读）：返回操作后的未读数，前端直接刷新角标。
 */
@Schema(description = "标记已读结果")
public record ReadResultResponse(

        @Schema(description = "操作后的未读总数")
        int unreadCount
) {
}