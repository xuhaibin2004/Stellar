package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.ReportCreateRequest;
import com.stellarloft.governance.vo.ReportCreatedResponse;
import com.stellarloft.governance.vo.ReportItem;
import com.stellarloft.governance.service.ReportService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户侧举报接口：提交 / 我的举报。
 */
@Tag(name = "治理-举报", description = "提交举报 / 我的举报")
@Validated
@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;

    @Operation(summary = "提交举报", description = "需登录；五类目标；重复待处理举报 409/20006；1 小时最多 20 条")
    @PostMapping
    public ResponseEntity<ApiResponse<ReportCreatedResponse>> create(
            @Valid @RequestBody ReportCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        ReportCreatedResponse created = reportService.create(currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(created));
    }

    @Operation(summary = "我的举报", description = "需登录；仅本人，按提交时间倒序")
    @GetMapping("/mine")
    public ApiResponse<PageResult<ReportItem>> mine(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(reportService.pageMine(currentUser.userId(), page, pageSize));
    }
}