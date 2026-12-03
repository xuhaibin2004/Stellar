package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 无登录态封禁申诉提交请求（{@code POST /api/appeals/ban}）。
 *
 * <p>凭证核验在 identity 侧完成（三维度限流 + 哑哈希防计时侧信道 + 统一
 * {@code BAD_CREDENTIALS}），<b>不签发任何 JWT</b>；核验通过且确为 BANNED 才受理。
 */
@Schema(description = "封禁申诉提交请求（无登录态）")
public record BanAppealCreateRequest(

        @Schema(description = "登录账号（用户名 / 邮箱 / 手机号）")
        @NotBlank(message = "账号不能为空")
        @Size(max = 128, message = "账号不合法")
        String account,

        @Schema(description = "账号密码")
        @NotBlank(message = "密码不能为空")
        @Size(max = 128, message = "密码不合法")
        String password,

        @Schema(description = "申诉理由，10-1000 字")
        @NotBlank(message = "申诉理由不能为空")
        @Size(max = 1000, message = "申诉理由最多 1000 个字符")
        String reason,

        @Schema(description = "可选举证：站内相对路径数组，最多 5 条", nullable = true)
        List<String> evidenceUrls
) {
}
