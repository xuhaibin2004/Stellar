package com.stellarloft.identity.controller;

import com.stellarloft.identity.service.AccountExportDownload;
import com.stellarloft.identity.vo.AccountExportRequestResponse;
import com.stellarloft.identity.vo.AccountExportStatusResponse;
import com.stellarloft.identity.service.AccountExportService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 数据导出接口（190–192），全部需登录。 */
@Tag(name = "账号-数据导出", description = "发起 / 状态 / 下载本人数据导出")
@RestController
@RequestMapping("/api/account/export")
@RequiredArgsConstructor
public class AccountExportController {

    private final AccountExportService exportService;

    @Operation(summary = "发起数据导出", description = "异步打包；在途任务重复发起 → 400/10001")
    @PostMapping
    public ApiResponse<AccountExportRequestResponse> request(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(exportService.request(currentUser.userId()));
    }

    @Operation(summary = "读取导出状态", description = "返回最新任务；无任务时字段为 null")
    @GetMapping
    public ApiResponse<AccountExportStatusResponse> status(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(exportService.status(currentUser.userId()));
    }

    @Operation(summary = "下载导出包", description = "仅本人、COMPLETED 且 7 天内可下载；否则 404/20004")
    @GetMapping("/download")
    public ResponseEntity<Resource> download(@AuthenticationPrincipal AuthPrincipal currentUser) {
        AccountExportDownload download = exportService.download(currentUser.userId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + download.filename() + "\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(download.fileSize())
                .body(download.resource());
    }
}