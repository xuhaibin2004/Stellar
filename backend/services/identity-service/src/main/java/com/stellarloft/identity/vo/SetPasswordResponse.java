package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 无密码用户设置初始密码结果 */
@Schema(description = "设置初始登录密码响应")
public record SetPasswordResponse(

        @Schema(description = "当前账号是否已设置登录密码（成功后恒 true）")
        boolean hasPassword) {
}
