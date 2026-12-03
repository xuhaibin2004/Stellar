package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 登录态申诉提交请求（{@code POST /api/appeals}）：{@code USER_MUTE} / {@code CONTENT_*} 四类。
 *
 * <p>{@code USER_BAN} 必须走无登录态入口 {@code POST /api/appeals/ban}（被封禁用户拿不到 JWT）。
 *
 * <p>{@code evidenceUrls} 是<b>站内相对路径</b>数组（如 {@code /uploads/2026/03/x.png}）：
 * 服务端显式拒绝 {@code http://} / {@code https://} / {@code //} / {@code javascript:} / {@code data:}，
 * 落库时序列化为 JSON 数组字符串。
 */
@Schema(description = "登录态申诉提交请求")
public record AppealCreateRequest(

        @Schema(description = "申诉类型：USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE")
        @NotBlank(message = "申诉类型不能为空")
        @Size(max = 24, message = "申诉类型不合法")
        String appealType,

        @Schema(description = "目标类型：USER / POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT")
        @NotBlank(message = "目标类型不能为空")
        @Size(max = 16, message = "目标类型不合法")
        String targetType,

        @Schema(description = "目标 ID（账号类固定为本人 ID）")
        @NotNull(message = "目标 ID 不能为空")
        @Positive(message = "目标 ID 不合法")
        Long targetId,

        @Schema(description = "申诉理由，10-1000 字")
        @NotBlank(message = "申诉理由不能为空")
        @Size(max = 1000, message = "申诉理由最多 1000 个字符")
        String reason,

        @Schema(description = "可选举证：站内相对路径数组，最多 5 条", nullable = true)
        List<String> evidenceUrls
) {
}
