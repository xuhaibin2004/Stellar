package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 修改资料请求：昵称、简介、技术栈标签（全量覆盖）。
 */
@Schema(description = "修改资料请求")
public record UpdateMeRequest(

        @Schema(description = "昵称，1-32 字符", example = "星野")
        @NotBlank(message = "昵称不能为空")
        @Size(max = 32, message = "昵称不能超过 32 个字符")
        String nickname,

        @Schema(description = "简介，≤255 字符", example = "Java / 后端", nullable = true)
        @Size(max = 255, message = "简介不能超过 255 个字符")
        String bio,

        @Schema(description = "技术栈标签：最多 8 个、每个 ≤32 字符，自动去空白去重；不传视为清空")
        List<@Size(max = 32, message = "单个标签不能超过 32 个字符") String> techTags
) {
}