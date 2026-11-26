package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 发表问题评论 / 回复。
 *
 * <p>Bean Validation 的 {@code @Size} 按 UTF-16 计数，Service 层仍按 codePointCount 再校验一次，
 * 与帖子评论一致（emoji 边界不会出现「前端过、后端拒」的错位）。
 */
@Schema(description = "发表问题评论 / 回复")
public record QuestionCommentCreateRequest(

        @Schema(description = "纯文本内容，1–1000 字")
        @NotBlank(message = "评论内容不能为空")
        @Size(max = 1000, message = "评论内容最多 1000 个字符")
        String content,

        @Schema(description = "回复的父评论 ID；顶级评论为 null", nullable = true)
        @Positive(message = "父评论 ID 不合法")
        Long parentId
) {
}