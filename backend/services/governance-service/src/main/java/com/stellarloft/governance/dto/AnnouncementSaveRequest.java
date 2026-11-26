package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 公告新建 / 编辑请求（全量覆盖；不接收 status —— 状态只能经 publish / archive 流转）。
 */
@Schema(description = "公告保存请求")
public record AnnouncementSaveRequest(

        @Schema(description = "标题（2-120 字符）")
        @NotBlank(message = "标题不能为空")
        @Size(max = 120, message = "标题最多 120 个字符")
        String title,

        @Schema(description = "Markdown 正文（非空且 ≤20000 字符）")
        @NotBlank(message = "正文不能为空")
        @Size(max = 20000, message = "正文最多 20000 个字符")
        String contentMarkdown,

        @Schema(description = "级别：NORMAL（默认）/ IMPORTANT")
        String level,

        @Schema(description = "是否置顶")
        @NotNull(message = "请选择是否置顶")
        Boolean pinned
) {
}