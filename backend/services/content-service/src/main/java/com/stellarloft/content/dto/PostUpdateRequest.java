package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 更新帖子请求（字段与创建一致；标签全量覆盖）。
 * 对已发布帖子保存时始终按发布校验（内容仍公开可见）；publish 仅用于草稿转发布。
 */
@Schema(description = "更新帖子请求")
public record PostUpdateRequest(

        @Schema(description = "标题；草稿可空，发布须 5-120 字符")
        @Size(max = 120, message = "标题最多 120 个字符")
        String title,

        @Schema(description = "Markdown 原文；草稿可空，发布须非空且 ≤100000 字符")
        @Size(max = 100000, message = "正文最多 100000 个字符")
        String contentMarkdown,

        @Schema(description = "板块 ID")
        @NotNull(message = "请选择板块")
        Long boardId,

        @Schema(description = "标签名列表（≤5 个，每个 ≤20 字符；全量覆盖）")
        @Size(max = 5, message = "标签最多 5 个")
        List<@Size(max = 20, message = "单个标签最多 20 个字符") String> tagNames,

        @Schema(description = "是否发布（仅对草稿生效：草稿 + true → 转发布）")
        boolean publish
) {
}