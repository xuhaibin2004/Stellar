package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.notification.vo.NotificationPreferenceResponse;
import com.stellarloft.notification.dto.UpdateNotificationPreferenceRequest;
import com.stellarloft.notification.service.NotificationPreferenceService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通知偏好接口：只操作当前登录用户，接口没有 userId 参数，别人的偏好无从读写。
 * 路径 /api/notifications/preferences 已被既有 /api/notifications/** 认证规则覆盖。
 */
@Tag(name = "通知偏好", description = "六个开关的读取与全量覆盖")
@Validated
@RestController
@RequestMapping("/api/notifications/preferences")
@RequiredArgsConstructor
public class NotificationPreferenceController {

    private final NotificationPreferenceService preferenceService;

    @Operation(summary = "读取通知偏好", description = "需登录；无偏好行返回六项全 true，不写库")
    @GetMapping
    public ApiResponse<NotificationPreferenceResponse> get(@AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(preferenceService.get(currentUser.userId()));
    }

    @Operation(summary = "更新通知偏好", description = "需登录；六项全量覆盖并 upsert；缺字段 400/10001")
    @PutMapping
    public ApiResponse<NotificationPreferenceResponse> update(
            @Valid @RequestBody UpdateNotificationPreferenceRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(preferenceService.update(currentUser.userId(), request));
    }
}