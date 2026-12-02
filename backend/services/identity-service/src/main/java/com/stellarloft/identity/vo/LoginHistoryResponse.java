package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 登录历史分页响应：分页字段名与全站 {@code PageResult}（list/total/page/pageSize）保持一致，
 * 额外内嵌 {@code retentionDays} 供前端提示「仅保留近 N 天记录」。
 */
@Schema(description = "登录历史分页响应")
public record LoginHistoryResponse(
        List<LoginHistoryItem> list,
        int total,
        int page,
        int pageSize,
        @Schema(description = "审计保留天数（默认 30），超出窗口的历史已被定时任务清理") int retentionDays) {
}
