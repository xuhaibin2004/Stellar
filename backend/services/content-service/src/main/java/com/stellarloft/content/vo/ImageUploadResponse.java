package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 内容图片上传响应。
 */
@Schema(description = "内容图片上传结果")
public record ImageUploadResponse(

        @Schema(description = "图片相对路径，如 /uploads/posts/2026/11/xxx.png")
        String url
) {
}