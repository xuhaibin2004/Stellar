package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 后台新建标签请求（标签治理轮次新增）。
 *
 * <p>名称与别名都要走 {@code TagNames} 归一化、敏感词校验与「别名 / 标签名不能重名」校验（I1）；
 * 新建出来的标签一律是启用状态。
 */
@Schema(description = "后台新建标签请求")
public record TagCreateRequest(

        @Schema(description = "标签名（≤20 字符；大小写不敏感唯一）")
        @NotBlank(message = "标签名不能为空")
        @Size(max = 20, message = "标签名最多 20 个字符")
        String name,

        @Schema(description = "标签简介（≤200 字符，可空）", nullable = true)
        @Size(max = 200, message = "标签简介最多 200 个字符")
        String description,

        @Schema(description = "别名列表（≤10 个，每个 ≤20 字符；可空）", nullable = true)
        @Size(max = 10, message = "别名最多 10 个")
        List<@NotBlank(message = "别名不能为空") @Size(max = 20, message = "单个别名最多 20 个字符") String> aliases
) {
}
