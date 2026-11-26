package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 152 关闭成功：enabled=false。 */
@Schema(description = "关闭两步验证结果")
public record TwoFactorDisableResponse(boolean enabled) {
}