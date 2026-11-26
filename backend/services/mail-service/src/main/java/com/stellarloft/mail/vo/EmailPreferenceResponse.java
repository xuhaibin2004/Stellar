package com.stellarloft.mail.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 邮件偏好（接口 135 / 136）。
 *
 * <p>无偏好行时返回 enabled=false、五类 true、免打扰关闭（22:00 / 08:00）——
 * 与「无行 = 总开关关闭」的语义一致，不写库、不建行。
 */
@Schema(description = "邮件偏好（无行时 enabled=false / 五类 true / 免打扰关闭）")
public record EmailPreferenceResponse(
        @Schema(description = "邮件总开关") boolean enabled,
        @Schema(description = "注册邮箱；未填写为 null", nullable = true) String email,
        @Schema(description = "是否有可用邮箱") boolean emailAvailable,
        @Schema(description = "评论与回复") boolean commentEnabled,
        @Schema(description = "@提醒") boolean mentionEnabled,
        @Schema(description = "问答") boolean qaEnabled,
        @Schema(description = "关注") boolean followEnabled,
        @Schema(description = "通知摘要") boolean digestEnabled,
        @Schema(description = "邮件免打扰开关") boolean quietEnabled,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm")
        @Schema(description = "免打扰开始时间（HH:mm，Asia/Shanghai）", example = "22:00")
        LocalTime quietStart,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm")
        @Schema(description = "免打扰结束时间（HH:mm，Asia/Shanghai）", example = "08:00")
        LocalTime quietEnd,
        @Schema(description = "最近一次成功投递时间；从未发送为 null", nullable = true)
        LocalDateTime lastSentAt) {
}