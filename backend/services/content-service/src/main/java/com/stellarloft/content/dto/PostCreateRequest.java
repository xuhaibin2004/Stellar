package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 创建帖子请求。
 * 草稿（publish=false）允许标题/正文为空；publish=true 时按发布校验（Service 层）。
 */
@Schema(description = "创建帖子请求")
public record PostCreateRequest(

        @Schema(description = "标题；草稿可空，发布须 5-120 字符")
        @Size(max = 120, message = "标题最多 120 个字符")
        String title,

        @Schema(description = "Markdown 原文；草稿可空，发布须非空且 ≤100000 字符")
        @Size(max = 100000, message = "正文最多 100000 个字符")
        String contentMarkdown,

        @Schema(description = "板块 ID")
        @NotNull(message = "请选择板块")
        Long boardId,

        @Schema(description = "标签名列表（≤5 个，每个 ≤20 字符；自动去空、大小写不敏感去重）")
        @Size(max = 5, message = "标签最多 5 个")
        List<@Size(max = 20, message = "单个标签最多 20 个字符") String> tagNames,

        @Schema(description = "是否直接发布（缺省为 false，即保存草稿）")
        boolean publish
) {
}