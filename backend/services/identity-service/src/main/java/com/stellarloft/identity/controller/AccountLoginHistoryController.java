package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.service.AccountLoginHistoryService;
import com.stellarloft.identity.vo.LoginHistoryResponse;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录历史自主查询：需登录；只返回当前用户自己的登录审计记录。
 * SecurityConfig 既有的 {@code /api/account/**} authenticated 规则自动覆盖本端点，安全链零改动。
 */
@Tag(name = "账号安全", description = "两步验证 / 登录设备 / 登录历史")
@Validated
@RestController
@RequestMapping("/api/account/login-history")
@RequiredArgsConstructor
public class AccountLoginHistoryController {

    private final AccountLoginHistoryService accountLoginHistoryService;

    @Operation(summary = "登录历史列表",
            description = "需登录；只查本人的 t_login_audit 记录（含成功 / 失败 / 拦截 / 两步验证挑战 / 限流）；"
                    + "result 可选筛选，days 可选回溯天数（≤30，且不超过审计保留窗口）；"
                    + "IP 仅返回脱敏值，绝无完整 IP；仅保留 retentionDays 天内记录")
    @GetMapping
    public ApiResponse<LoginHistoryResponse> list(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "page", defaultValue = "1") @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1") @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @RequestParam(name = "result", required = false) String result,
            @RequestParam(name = "days", required = false)
            @Min(value = 1, message = "days 至少为 1") @Max(value = 30, message = "days 最多 30") Integer days) {
        return ApiResponse.ok(accountLoginHistoryService.list(currentUser.userId(), page, pageSize, result, days));
    }
}
