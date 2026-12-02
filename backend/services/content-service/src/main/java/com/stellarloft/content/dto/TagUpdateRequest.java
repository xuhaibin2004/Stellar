package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 后台标签编辑请求（标签治理轮次新增，在原有「仅改名」的基础上扩展）。
 *
 * <ul>
 *   <li>{@code keepOldNameAsAlias=true} 时把旧名字加成别名（默认 false，兼容既有改名行为）；</li>
 *   <li>{@code description} 传 null 表示不改简介。</li>
 * </ul>
 */
@Schema(description = "后台标签编辑请求")
public record TagUpdateRequest(

        @Schema(description = "标签名（≤20 字符）")
        @NotBlank(message = "标签名不能为空")
        @Size(max = 20, message = "标签名最多 20 个字符")
        String name,

        @Schema(description = "标签简介（≤200 字符；不传表示不修改）", nullable = true)
        @Size(max = 200, message = "标签简介最多 200 个字符")
        String description,

        @Schema(description = "是否把旧名字保留为别名（默认 false）", nullable = true)
        Boolean keepOldNameAsAlias
) {
}
