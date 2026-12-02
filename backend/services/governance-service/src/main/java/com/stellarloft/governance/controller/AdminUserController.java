package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.AdminReputationAdjustRequest;
import com.stellarloft.governance.dto.AdminRoleUpdateRequest;
import com.stellarloft.governance.dto.AdminUserDisableRequest;
import com.stellarloft.governance.dto.PunishRequest;
import com.stellarloft.governance.service.PunishmentService;
import com.stellarloft.security.AuthPrincipal;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.governance.client.UserFacade;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台用户管理：列表 + 处罚 + 角色升降 / DISABLED 启停 / 人工调分；后四者仅 ADMIN
 * ——方法级 {@code @PreAuthorize} 覆写类级。
 * 目标角色校验在 UserFacade 内（版主只能处罚 USER，ADMIN 不可被处罚）。
 */
@Tag(name = "治理-后台用户", description = "用户列表 / 封禁 / 解封 / 禁言 / 解除禁言 / 角色升降 / 停用 / 启用 / 人工调分")
@Validated
@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")
@RequiredArgsConstructor
public class AdminUserController {

    private final UserFacade userService;
    private final PunishmentService punishmentService;

    @Operation(summary = "后台用户列表", description = "keyword 匹配用户名/昵称；status=ALL|ACTIVE|BANNED|DISABLED；不含 email/phone")
    @GetMapping
    public ApiResponse<PageResult<AdminUserItem>> list(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "status", defaultValue = "ALL") String status,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        if (!"ALL".equals(status) && !"ACTIVE".equals(status) && !"BANNED".equals(status)
                && !"DISABLED".equals(status)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "status 仅支持 ALL / ACTIVE / BANNED / DISABLED");
        }
        return ApiResponse.ok(userService.adminPage(keyword, status, page, pageSize));
    }

    @Operation(summary = "封禁", description = "days 留空为永久，1-3650 为限期；同时清空禁言；不能封禁自己或管理员")
    @PostMapping("/{id}/ban")
    public ApiResponse<AdminUserItem> ban(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @Valid @RequestBody PunishRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(punishmentService.ban(currentUser.userId(), id, request.days(), request.reason()));
    }

    @Operation(summary = "解封", description = "幂等；不会把 DISABLED 账号误恢复为 ACTIVE")
    @PostMapping("/{id}/unban")
    public ApiResponse<AdminUserItem> unban(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(punishmentService.unban(currentUser.userId(), id));
    }

    @Operation(summary = "禁言", description = "days 必填 1-365；可登录可浏览，禁止发帖/评论/提问/回答/编辑内容")
    @PostMapping("/{id}/mute")
    public ApiResponse<AdminUserItem> mute(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @Valid @RequestBody PunishRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        if (request.days() == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "禁言天数不能为空");
        }
        return ApiResponse.ok(punishmentService.mute(currentUser.userId(), id, request.days(), request.reason()));
    }

    @Operation(summary = "解除禁言", description = "幂等")
    @PostMapping("/{id}/unmute")
    public ApiResponse<AdminUserItem> unmute(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(punishmentService.unmute(currentUser.userId(), id));
    }

    /** 以下四个动作涉权属变更（角色 / 账号存续 / 声望），仅 ADMIN——方法级 @PreAuthorize 覆写类级 MODERATOR+ADMIN */
    @Operation(summary = "角色升降", description = "仅 ADMIN；角色合法取值与升降规则由 user 模块校验")
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/{id}/role")
    public ApiResponse<AdminUserItem> changeRole(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @Valid @RequestBody AdminRoleUpdateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(punishmentService.changeRole(currentUser.userId(), id, request.role(), request.reason()));
    }

    @Operation(summary = "停用账号", description = "仅 ADMIN；DISABLED 保留数据仅禁止登录，解封不会误恢复为 ACTIVE")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/{id}/disable")
    public ApiResponse<AdminUserItem> disable(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @Valid @RequestBody AdminUserDisableRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(punishmentService.disableUser(currentUser.userId(), id, request.reason()));
    }

    @Operation(summary = "启用账号", description = "仅 ADMIN；DISABLED → ACTIVE，不影响 BANNED")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/{id}/enable")
    public ApiResponse<AdminUserItem> enable(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(punishmentService.enableUser(currentUser.userId(), id));
    }

    @Operation(summary = "人工调分", description = "仅 ADMIN；声望 0 下限截断时名义值与实际值不同，结果回传前后声望与等级")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/{id}/reputation")
    public ApiResponse<AdminReputationAdjustResponse> adjustReputation(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @Valid @RequestBody AdminReputationAdjustRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(
                punishmentService.adjustReputation(currentUser.userId(), id, request.delta(), request.reason()));
    }
}