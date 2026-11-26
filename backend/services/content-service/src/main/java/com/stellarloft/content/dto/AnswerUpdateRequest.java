package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 编辑回答请求：字段与写回答一致（内容 1-20000）。
 */
@Schema(description = "编辑回答请求")
public record AnswerUpdateRequest(

        @Schema(description = "Markdown 正文（1-20000 字符）")
        @NotBlank(message = "回答内容不能为空")
        @Size(max = 20000, message = "回答内容最多 20000 个字符")
        String contentMarkdown
) {
}