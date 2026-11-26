package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 解绑第三方 OAuth 账号结果 */
@Schema(description = "解绑第三方 OAuth 账号响应")
public record OAuthUnbindResponse(

        @Schema(description = "已解绑的平台标识", example = "GITHUB")
        String provider,

        @Schema(description = "是否解绑成功")
        boolean unbound) {
}
