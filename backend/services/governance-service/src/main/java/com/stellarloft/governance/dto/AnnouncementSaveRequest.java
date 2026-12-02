package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 公告新建 / 编辑请求（全量覆盖；不接收 status —— 状态只能经 publish / archive / schedule 流转）。
 * forcePopup / popupExpiresAt 为 null 时更新语义是「保持不变」。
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
        Boolean pinned,

        @Schema(description = "是否对在线 / 新登录用户强制弹窗（仅 IMPORTANT 可开启；null = 更新时保持不变）")
        Boolean forcePopup,

        @Schema(description = "强制弹窗有效截止时间（需晚于当前时间且不早于定时发布时间；null = 保持不变）")
        LocalDateTime popupExpiresAt
) {

    /** 兼容既有调用（不含弹窗策略的保存）：forcePopup / popupExpiresAt 缺省 null（保持不变语义） */
    public AnnouncementSaveRequest(String title, String contentMarkdown, String level, Boolean pinned) {
        this(title, contentMarkdown, level, pinned, null, null);
    }
}
