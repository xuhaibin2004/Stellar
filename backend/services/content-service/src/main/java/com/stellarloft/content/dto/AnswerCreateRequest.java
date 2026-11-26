package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 回答请求（写回答与编辑回答共用字段约束）。
 */
@Schema(description = "回答请求")
public record AnswerCreateRequest(

        @Schema(description = "Markdown 正文（1-20000 字符）")
        @NotBlank(message = "回答内容不能为空")
        @Size(max = 20000, message = "回答内容最多 20000 个字符")
        String contentMarkdown
) {
}