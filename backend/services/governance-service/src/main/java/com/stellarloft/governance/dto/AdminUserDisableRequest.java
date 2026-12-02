package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 停用账号请求（仅 ADMIN）。
 *
 * <p>DISABLED 与 BANNED 是不同状态：停用保留数据仅禁止登录，解封不会误恢复停用账号；
 * 状态机校验在 user 模块，DTO 只保证原因非空且长度受控。
 */
@Schema(description = "停用账号请求")
public record AdminUserDisableRequest(

        @Schema(description = "停用原因，1-255 字符")
        @NotBlank(message = "停用原因不能为空")
        @Size(max = 255, message = "停用原因不能超过 255 字")
        String reason) {
}
