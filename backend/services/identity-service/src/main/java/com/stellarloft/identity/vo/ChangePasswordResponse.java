package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 148 修改密码结果：reloginRequired 恒 true（全部 refresh token 已吊销）。 */
@Schema(description = "修改密码结果")
public record ChangePasswordResponse(
        @Schema(description = "是否修改成功")
        boolean changed,
        @Schema(description = "是否需要重新登录（恒 true）")
        boolean reloginRequired) {
}