package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.notification.vo.GenerateDigestResponse;
import com.stellarloft.notification.vo.NotificationDigestDetailResponse;
import com.stellarloft.notification.vo.NotificationDigestSettingResponse;
import com.stellarloft.notification.vo.NotificationDigestSummaryResponse;
import com.stellarloft.notification.dto.UpdateNotificationDigestSettingRequest;
import com.stellarloft.notification.service.NotificationDigestService;
import com.stellarloft.notification.domain.service.DigestWindow;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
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

import java.time.LocalDateTime;

/**
 * 通知摘要接口：设置读写 / 历史列表 / 详情 / 立即生成。
 *
 * <p>路径都在既有 /api/notifications/** 的认证规则下，不额外暴露公开路径。
 * 接口没有 userId 参数：只能操作当前登录用户自己的设置与摘要。
 */
@Tag(name = "通知摘要", description = "摘要设置 / 历史摘要 / 立即生成")
@Validated
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationDigestController {

    private final NotificationDigestService digestService;

    @Operation(summary = "读取摘要设置", description = "需登录；无设置行返回 enabled=false / DAILY / 9 / 1，不写库")
    @GetMapping("/digest-settings")
    public ApiResponse<NotificationDigestSettingResponse> getSetting(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(digestService.getSetting(currentUser.userId()));
    }

    @Operation(summary = "更新摘要设置", description = "需登录；四个字段全量覆盖；非法 frequency / hour / day → 400/10001")
    @PutMapping("/digest-settings")
    public ApiResponse<NotificationDigestSettingResponse> updateSetting(
            @Valid @RequestBody UpdateNotificationDigestSettingRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(digestService.updateSetting(currentUser.userId(), request));
    }

    @Operation(summary = "摘要列表", description = "需登录；period_end 倒序；page/pageSize 分页")
    @GetMapping("/digests")
    public ApiResponse<PageResult<NotificationDigestSummaryResponse>> list(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(digestService.listDigests(currentUser.userId(), page, pageSize));
    }

    @Operation(summary = "摘要详情", description = "需登录；他人的摘要与不存在同为 404/20004")
    @GetMapping("/digests/{id}")
    public ApiResponse<NotificationDigestDetailResponse> detail(
            @PathVariable("id") @Positive(message = "摘要 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(digestService.getDigest(currentUser.userId(), id));
    }

    @Operation(summary = "立即生成摘要",
            description = "需登录；忽略 enabled；同一小时重复调用幂等返回同一份；无未读时 digest=null")
    @PostMapping("/digests/generate")
    public ApiResponse<GenerateDigestResponse> generate(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(digestService.generateNow(currentUser.userId(),
                LocalDateTime.now(DigestWindow.ZONE)));
    }
}
