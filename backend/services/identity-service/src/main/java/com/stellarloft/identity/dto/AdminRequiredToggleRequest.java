package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** 202 强制两步验证开关请求；缺 required → 400/10001。 */
@Schema(description = "强制两步验证开关请求")
public record AdminRequiredToggleRequest(

        @NotNull(message = "required 不能为空")
        @Schema(description = "true = 开启强制（下次登录须先完成注册）；false = 撤销强制")
        Boolean required) {
}