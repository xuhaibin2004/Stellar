package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;

/**
 * 公告定时发布排期请求（后台仅 ADMIN；时间合法性由服务层结合 Clock 校验）。
 */
@Schema(description = "公告定时发布请求")
public record AnnouncementScheduleRequest(

        @Schema(description = "定时发布时间（需晚于当前时间 30 秒以上）")
        @NotNull(message = "定时发布时间不能为空")
        LocalDateTime scheduledPublishAt
) {
}
