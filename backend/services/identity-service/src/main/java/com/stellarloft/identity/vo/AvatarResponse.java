package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "头像上传响应")
public record AvatarResponse(

        @Schema(description = "头像相对路径，如 /uploads/avatars/xxx.png")
        String avatarUrl
) {
}