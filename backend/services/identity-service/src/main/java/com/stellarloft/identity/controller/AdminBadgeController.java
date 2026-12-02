package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.dto.AdminBadgeGrantRequest;
import com.stellarloft.identity.dto.AdminBadgeSaveRequest;
import com.stellarloft.identity.dto.AdminBadgeUpdateRequest;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.vo.BadgeAdminItem;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 徽章后台：定义 CRUD 与人工颁撤（仅 ADMIN）。
 *
 * <p>归属 identity 而非 governance：徽章表结构与防环依赖（{@code BadgeServiceImpl}）
 * 完全内聚在 user 模块，参照 {@code AdminTagController} + {@code AuditRecorder} 模式原地暴露，
 * 免去纯透传的跨服 Feign 胶水。审计经 Outbox 同步落 {@code t_moderation_log}
 * （CRUD 为 BADGE 目标；手颁 / 回收以用户为目标）。网关由 {@code stellar-identity-route}
 * （order 3）的 {@code /api/admin/badges/**} 与 {@code /api/admin/users/{id}/badges/**} 承接。
 *
 * <p>硬约束：{@code is_system=1} 不可删 / 不可改 code / 不可停用；停用徽章禁止新授予；
 * 已有持有者的徽章只能停用不能删。
 */
@Tag(name = "后台-徽章", description = "徽章 CRUD 与人工颁撤（仅 ADMIN）")
@RestController
@RequiredArgsConstructor
@Validated
@PreAuthorize("hasRole('ADMIN')")
public class AdminBadgeController {

    private final BadgeService badgeService;

    @Operation(summary = "后台徽章全量列表（含持有人数）", description = "含停用徽章；持有人数一次 GROUP BY 组装")
    @GetMapping("/api/admin/badges")
    public ApiResponse<List<BadgeAdminItem>> list() {
        return ApiResponse.ok(badgeService.listAllForAdmin());
    }

    @Operation(summary = "新建自定义徽章", description = "is_system 恒 0；code 一经创建永久占坑（冲突 409/20007）")
    @PostMapping("/api/admin/badges")
    public ApiResponse<BadgeAdminItem> create(@Valid @RequestBody AdminBadgeSaveRequest request,
                                              @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(badgeService.createBadge(currentUser.userId(), request));
    }

    @Operation(summary = "修改徽章", description = "code 只读不可改；系统内置徽章不可停用")
    @PutMapping("/api/admin/badges/{id}")
    public ApiResponse<BadgeAdminItem> update(@PathVariable("id") @Positive(message = "徽章 ID 不合法") Long id,
                                              @Valid @RequestBody AdminBadgeUpdateRequest request,
                                              @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(badgeService.updateBadge(currentUser.userId(), id, request));
    }

    @Operation(summary = "删除徽章", description = "系统内置 / 已有持有者 → 409/20005；无人持有才逻辑删")
    @DeleteMapping("/api/admin/badges/{id}")
    public ApiResponse<Void> delete(@PathVariable("id") @Positive(message = "徽章 ID 不合法") Long id,
                                    @AuthenticationPrincipal AuthPrincipal currentUser) {
        badgeService.deleteBadge(currentUser.userId(), id);
        return ApiResponse.ok();
    }

    @Operation(summary = "手动授予徽章", description = "幂等：已持有 granted=false；停用徽章 → 409/20005")
    @PostMapping("/api/admin/users/{userId}/badges")
    public ApiResponse<Boolean> grant(@PathVariable("userId") @Positive(message = "用户 ID 不合法") Long userId,
                                      @Valid @RequestBody AdminBadgeGrantRequest request,
                                      @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(badgeService.grantManual(currentUser.userId(), userId,
                request.badgeCode(), request.reason()));
    }

    @Operation(summary = "撤销徽章", description = "未持有 → 404/20004；撤销后可重新授予")
    @DeleteMapping("/api/admin/users/{userId}/badges/{badgeCode}")
    public ApiResponse<Void> revoke(@PathVariable("userId") @Positive(message = "用户 ID 不合法") Long userId,
                                    @PathVariable("badgeCode") String badgeCode,
                                    @RequestParam(name = "reason", required = false)
                                    @Size(max = 255, message = "撤销原因不能超过 255 字") String reason,
                                    @AuthenticationPrincipal AuthPrincipal currentUser) {
        badgeService.revokeManual(currentUser.userId(), userId, badgeCode, reason);
        return ApiResponse.ok();
    }
}
