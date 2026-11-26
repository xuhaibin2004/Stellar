package com.stellarloft.mail.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalTime;

/**
 * 更新邮件偏好（接口 136）：九个字段全量覆盖。
 *
 * <p>邮箱不在这里 —— 它来自注册信息，本轮只读、不验证、不换绑。
 * 缺字段由 {@code @NotNull} + 全局异常处理映射为 400/10001。
 *
 * <p>开始等于结束是跨字段约束，Bean Validation 表达不了，由 Service 校验为 400/10001。
 */
@Schema(description = "更新邮件偏好（九字段全量覆盖）")
public record UpdateEmailPreferenceRequest(
        @NotNull(message = "enabled 不能为空")
        @Schema(description = "邮件总开关") Boolean enabled,

        @NotNull(message = "commentEnabled 不能为空")
        @Schema(description = "评论与回复") Boolean commentEnabled,

        @NotNull(message = "mentionEnabled 不能为空")
        @Schema(description = "@提醒") Boolean mentionEnabled,

        @NotNull(message = "qaEnabled 不能为空")
        @Schema(description = "问答") Boolean qaEnabled,

        @NotNull(message = "followEnabled 不能为空")
        @Schema(description = "关注") Boolean followEnabled,

        @NotNull(message = "digestEnabled 不能为空")
        @Schema(description = "通知摘要") Boolean digestEnabled,

        @NotNull(message = "quietEnabled 不能为空")
        @Schema(description = "邮件免打扰开关") Boolean quietEnabled,

        @NotNull(message = "quietStart 不能为空")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm")
        @Schema(description = "免打扰开始时间（HH:mm，Asia/Shanghai）", example = "22:00")
        LocalTime quietStart,

        @NotNull(message = "quietEnd 不能为空")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm")
        @Schema(description = "免打扰结束时间（HH:mm，Asia/Shanghai）", example = "08:00")
        LocalTime quietEnd) {
}