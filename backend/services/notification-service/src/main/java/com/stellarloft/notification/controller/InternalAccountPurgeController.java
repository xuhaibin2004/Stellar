package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.notification.service.NotificationAccountPurgeService;
import com.stellarloft.notification.service.NotificationStreamService;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 通知域账号注销清理内部 RPC。 */
@Hidden
@RestController
@RequestMapping("/internal/users")
public class InternalAccountPurgeController {

    private final NotificationAccountPurgeService purgeService;
    private final NotificationStreamService streamService;

    public InternalAccountPurgeController(NotificationAccountPurgeService purgeService,
                                          NotificationStreamService streamService) {
        this.purgeService = purgeService;
        this.streamService = streamService;
    }

    @DeleteMapping("/{userId}/notification-data")
    public ApiResponse<Void> purge(@PathVariable Long userId) {
        purgeService.purge(userId);
        return ApiResponse.ok();
    }

    @DeleteMapping("/{userId}/stream")
    public ApiResponse<Void> disconnect(@PathVariable Long userId) {
        streamService.disconnect(userId);
        return ApiResponse.ok();
    }
}
