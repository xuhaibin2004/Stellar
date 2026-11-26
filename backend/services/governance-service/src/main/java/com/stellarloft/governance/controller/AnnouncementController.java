package com.stellarloft.governance.controller;

import com.stellarloft.governance.service.AnnouncementDetail;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.service.AnnouncementService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.stellarloft.governance.config.SecurityConfig;

/**
 * 公告公开接口（游客可读；SecurityConfig 对 GET /api/announcements/** 显式 permitAll）。
 * 仅返回 PUBLISHED；写操作在 /api/admin/announcements/**（仅 ADMIN）。
 */
@Tag(name = "公告", description = "公告列表 / 详情 / 首页横幅")
@Validated
@RestController
@RequestMapping("/api/announcements")
@RequiredArgsConstructor
public class AnnouncementController {

    private final AnnouncementService announcementService;

    @Operation(summary = "公告列表（游客）", description = "仅已发布公告；置顶优先，发布时间倒序")
    @GetMapping
    public ApiResponse<PageResult<AnnouncementListItem>> list(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(announcementService.pagePublished(page, pageSize));
    }

    @Operation(summary = "最新公告", description = "首页横幅用；limit 1-5（默认 3）")
    @GetMapping("/latest")
    public ApiResponse<List<AnnouncementListItem>> latest(
            @RequestParam(name = "limit", defaultValue = "3")
            @Min(value = 1, message = "limit 至少为 1")
            @Max(value = 5, message = "limit 最多 5") int limit) {
        return ApiResponse.ok(announcementService.latest(limit));
    }

    @Operation(summary = "公告详情（游客）", description = "Markdown 原文由前端渲染消毒；非已发布 → 404")
    @GetMapping("/{id}")
    public ApiResponse<AnnouncementDetail> detail(
            @PathVariable("id") @Min(value = 1, message = "公告 ID 不合法") Long id) {
        return ApiResponse.ok(announcementService.getPublished(id));
    }
}
