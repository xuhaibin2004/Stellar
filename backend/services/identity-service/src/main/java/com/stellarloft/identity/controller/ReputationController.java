package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.api.ReputationLogItem;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.config.SecurityConfig;

/**
 * 声望明细公开接口（游客可读；SecurityConfig 对 GET /api/users 下单段 + reputation 的路径显式
 * permitAll——既有的 /api/users/{id} 单段规则匹配不到本路径）。
 * 只暴露动作 / 增减 / 公开内容 ID 与时间，不暴露任何用户联系方式。
 */
@Tag(name = "声望", description = "声望明细（公开读）")
@Validated
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class ReputationController {

    private final UserService userService;

    @Operation(summary = "声望明细（游客）", description = "按时间倒序；delta 有正负；用户不存在 → 404")
    @GetMapping("/{id}/reputation")
    public ApiResponse<PageResult<ReputationLogItem>> logs(
            @PathVariable("id") @Min(value = 1, message = "用户 ID 不合法") Long id,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(userService.pageReputationLogs(id, page, pageSize,
                currentUser == null ? null : currentUser.userId()));
    }
}
