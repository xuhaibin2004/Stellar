package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 提问请求（提问即发布，无草稿字段）。
 *
 * <p>校验与帖子发布口径一致：标题 5–120、标签 1–5（单个 ≤20）、正文非空；
 * 正文上限 50000（问题比帖子短，列表页摘要不读正文）。
 */
@Schema(description = "提问请求")
public record QuestionCreateRequest(

        @Schema(description = "标题（5-120 字符）")
        @NotBlank(message = "标题不能为空")
        @Size(min = 5, max = 120, message = "标题须为 5-120 个字符")
        String title,

        @Schema(description = "Markdown 正文（1-50000 字符）")
        @NotBlank(message = "正文不能为空")
        @Size(max = 50000, message = "正文最多 50000 个字符")
        String contentMarkdown,

        @Schema(description = "板块 ID（字符串形式）")
        @NotNull(message = "请选择板块")
        @Positive(message = "板块 ID 不合法")
        Long boardId,

        @Schema(description = "标签名（1-5 个）")
        @NotEmpty(message = "请至少添加 1 个标签")
        @Size(max = 5, message = "标签最多 5 个")
        List<@NotBlank(message = "标签名不能为空") @Size(max = 20, message = "单个标签最多 20 个字符") String> tagNames
) {
}