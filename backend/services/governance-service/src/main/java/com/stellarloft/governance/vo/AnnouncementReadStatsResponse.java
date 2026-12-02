package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 公告已读统计响应（后台仅 ADMIN 可见）。
 */
@Schema(description = "公告已读统计")
public record AnnouncementReadStatsResponse(

        @Schema(description = "公告 ID（字符串形式）")
        Long announcementId,

        @Schema(description = "已读用户数")
        long readCount,

        @Schema(description = "已确认强制弹窗用户数")
        long acknowledgedCount
) {
}
