package com.stellarloft.governance.controller;

import com.stellarloft.governance.service.AnnouncementDetail;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.vo.AnnouncementPopupItem;
import com.stellarloft.governance.service.AnnouncementService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.stellarloft.governance.config.SecurityConfig;

/**
 * 公告公开接口：列表 / 详情 / 横幅游客可读（SecurityConfig 对 GET /api/announcements/** 显式 permitAll）；
 * 待确认弹窗拉取与已读 / 确认必须登录（SecurityConfig 中这两个规则排在公告 permitAll <b>之前</b>，防游客绕过）。
 * 仅返回 PUBLISHED；后台写操作在 /api/admin/announcements/**（仅 ADMIN）。
 */
@Tag(name = "公告", description = "公告列表 / 详情 / 首页横幅 / 强制弹窗")
@Validated
@RestController
@RequestMapping("/api/announcements")
@RequiredArgsConstructor
public class AnnouncementController {

    private final AnnouncementService announcementService;

    @Operation(summary = "公告列表", description = "仅已发布公告；置顶优先，发布时间倒序；登录用户附带 isRead / acknowledged")
    @GetMapping
    public ApiResponse<PageResult<AnnouncementListItem>> list(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多为 50") int pageSize) {
        return ApiResponse.ok(announcementService.pagePublished(page, pageSize,
                currentUser != null ? currentUser.userId() : null));
    }

    @Operation(summary = "最新公告", description = "首页横幅用；limit 1-5（默认 3）；登录用户附带已读态")
    @GetMapping("/latest")
    public ApiResponse<List<AnnouncementListItem>> latest(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "limit", defaultValue = "3")
            @Min(value = 1, message = "limit 至少为 1")
            @Max(value = 5, message = "limit 最多为 5") int limit) {
        return ApiResponse.ok(announcementService.latest(limit,
                currentUser != null ? currentUser.userId() : null));
    }

    @Operation(summary = "公告详情", description = "Markdown 原文由前端渲染消毒；非已发布 → 404；登录用户附带已读态")
    @GetMapping("/{id}")
    public ApiResponse<AnnouncementDetail> detail(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @PathVariable("id") @Min(value = 1, message = "公告 ID 不合法") Long id) {
        return ApiResponse.ok(announcementService.getPublished(id,
                currentUser != null ? currentUser.userId() : null));
    }

    @Operation(summary = "待确认强制弹窗", description = "需登录；未确认的 IMPORTANT 强弹公告（置顶优先，最多 5 条）；离线兜底权威库查询")
    @GetMapping("/pending-popups")
    public ApiResponse<List<AnnouncementPopupItem>> pendingPopups(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(announcementService.pendingPopups(currentUser.userId()));
    }

    @Operation(summary = "标记已读", description = "需登录；幂等（重复标记不覆盖首读时间）")
    @PostMapping("/{id}/read")
    public ApiResponse<Void> markRead(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @PathVariable("id") @Min(value = 1, message = "公告 ID 不合法") Long id) {
        announcementService.markRead(currentUser.userId(), id);
        return ApiResponse.ok();
    }

    @Operation(summary = "确认强制弹窗", description = "需登录；幂等（保留最早确认时间）")
    @PostMapping("/{id}/acknowledge")
    public ApiResponse<Void> acknowledge(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @PathVariable("id") @Min(value = 1, message = "公告 ID 不合法") Long id) {
        announcementService.acknowledge(currentUser.userId(), id);
        return ApiResponse.ok();
    }
}
