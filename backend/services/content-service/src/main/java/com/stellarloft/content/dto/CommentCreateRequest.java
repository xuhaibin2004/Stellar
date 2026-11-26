package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 发表评论 / 回复的请求体。
 *
 * <p>content 为纯文本（保留换行），不做 Markdown；长度上限与 t_comment.content 的
 * VARCHAR(1000) 对齐（MySQL 的字符数即码点数，Service 侧按码点校验）。
 */
@Schema(description = "发表评论请求")
public record CommentCreateRequest(

        @Schema(description = "评论内容（纯文本，1-1000 字符，保留换行）")
        @NotBlank(message = "评论内容不能为空")
        @Size(max = 1000, message = "评论内容最多 1000 个字符")
        String content,

        @Schema(description = "被回复的评论 ID（顶级评论留空）", nullable = true)
        @Positive(message = "父评论 ID 不合法")
        Long parentId
) {
}