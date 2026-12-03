package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 无登录态封禁申诉进度查询请求（{@code POST /api/appeals/ban/status}）。
 *
 * <p>仍然要求账号 + 密码：进度里含「申诉理由 / 审理备注」等内容，
 * 不能只凭账号就让人查到别人的申诉历史。
 *
 * <p><b>轮询约束</b>：identity 侧 {@code ban-verify-account:} 桶为 15 次 / 10 分钟，
 * 与 {@code POST /api/appeals/ban} 共用，前端轮询间隔必须 ≥ 60 秒（仅手动刷新或提交后单次查询）。
 */
@Schema(description = "封禁申诉进度查询请求（无登录态）")
public record BanAppealStatusRequest(

        @Schema(description = "登录账号（用户名 / 邮箱 / 手机号）")
        @NotBlank(message = "账号不能为空")
        @Size(max = 128, message = "账号不合法")
        String account,

        @Schema(description = "账号密码")
        @NotBlank(message = "密码不能为空")
        @Size(max = 128, message = "密码不合法")
        String password
) {
}
