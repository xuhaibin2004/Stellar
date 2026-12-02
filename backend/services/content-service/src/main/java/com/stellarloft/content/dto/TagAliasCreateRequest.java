package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 后台新增标签别名请求（标签治理轮次新增）。
 * 别名与标签名共用同一命名空间（I1），冲突返回 409/20007。
 */
@Schema(description = "后台新增标签别名请求")
public record TagAliasCreateRequest(

        @Schema(description = "别名（≤20 字符；大小写不敏感，与标签名互斥）")
        @NotBlank(message = "别名不能为空")
        @Size(max = 20, message = "别名最多 20 个字符")
        String alias
) {
}
