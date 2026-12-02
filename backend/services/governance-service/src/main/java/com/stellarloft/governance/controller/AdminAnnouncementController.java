package com.stellarloft.governance.controller;

import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.vo.AnnouncementReadStatsResponse;
import com.stellarloft.governance.dto.AnnouncementSaveRequest;
import com.stellarloft.governance.dto.AnnouncementScheduleRequest;
import com.stellarloft.governance.service.AnnouncementService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公告管理（仅 ADMIN：站点级配置与运营数据）。
 * URL 规则（/api/admin/** → MODERATOR/ADMIN）之外，方法级再收紧到 ADMIN。
 */
@Tag(name = "审核-公告管理", description = "公告 CRUD / 定时发布 / 发布 / 归档 / 已读统计（仅 ADMIN）")
@Validated
@RestController
@RequestMapping("/api/admin/announcements")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminAnnouncementController {

    private final AnnouncementService announcementService;

    @Operation(summary = "后台公告列表", description = "status=ALL|DRAFT|SCHEDULED|PUBLISHED|ARCHIVED（默认 ALL）")
    @GetMapping
    public ApiResponse<PageResult<AdminAnnouncementItem>> list(
            @RequestParam(name = "status", defaultValue = "ALL")
            @Pattern(regexp = "ALL|DRAFT|SCHEDULED|PUBLISHED|ARCHIVED",
                    message = "status 仅支持 ALL / DRAFT / SCHEDULED / PUBLISHED / ARCHIVED")
            String status,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(announcementService.adminPage(status, page, pageSize));
    }

    @Operation(summary = "新建公告", description = "创建为 DRAFT；不过敏感词（管理员内容）")
    @PostMapping
    public ResponseEntity<ApiResponse<AdminAnnouncementItem>> create(
            @Valid @RequestBody AnnouncementSaveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(announcementService.create(currentUser.userId(), request)));
    }

    @Operation(summary = "编辑公告", description = "全量覆盖；不改状态；已发布编辑保留原发布时间")
    @PutMapping("/{id}")
    public ApiResponse<AdminAnnouncementItem> update(
            @PathVariable("id") @Positive(message = "公告 ID 不合法") Long id,
            @Valid @RequestBody AnnouncementSaveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(announcementService.update(currentUser.userId(), id, request));
    }

    @Operation(summary = "设置定时发布", description = "DRAFT/SCHEDULED(调整时间)/ARCHIVED → SCHEDULED；已发布 → 409")
    @PostMapping("/{id}/schedule")
    public ApiResponse<AdminAnnouncementItem> schedule(
            @PathVariable("id") @Positive(message = "公告 ID 不合法") Long id,
            @Valid @RequestBody AnnouncementScheduleRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(announcementService.schedule(currentUser.userId(), id, request));
    }

    @Operation(summary = "撤销定时发布", description = "SCHEDULED → DRAFT 并清空排期；已到点被自动发布 → 409")
    @PostMapping("/{id}/cancel-schedule")
    public ApiResponse<AdminAnnouncementItem> cancelSchedule(
            @PathVariable("id") @Positive(message = "公告 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(announcementService.cancelSchedule(currentUser.userId(), id));
    }

    @Operation(summary = "已读统计", description = "已读用户数 / 已确认强制弹窗用户数")
    @GetMapping("/{id}/stats")
    public ApiResponse<AnnouncementReadStatsResponse> readStats(
            @PathVariable("id") @Positive(message = "公告 ID 不合法") Long id) {
        return ApiResponse.ok(announcementService.readStats(id));
    }

    @Operation(summary = "发布公告", description = "DRAFT/SCHEDULED(提前发布)/ARCHIVED → PUBLISHED；重复发布幂等")
    @PostMapping("/{id}/publish")
    public ApiResponse<AdminAnnouncementItem> publish(
            @PathVariable("id") @Positive(message = "公告 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(announcementService.publish(currentUser.userId(), id));
    }

    @Operation(summary = "归档公告", description = "PUBLISHED → ARCHIVED（前台消失）；草稿不能归档")
    @PostMapping("/{id}/archive")
    public ApiResponse<AdminAnnouncementItem> archive(
            @PathVariable("id") @Positive(message = "公告 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(announcementService.archive(currentUser.userId(), id));
    }

    @Operation(summary = "删除公告", description = "逻辑删除")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable("id") @Positive(message = "公告 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        announcementService.delete(currentUser.userId(), id);
        return ResponseEntity.noContent().build();
    }
}