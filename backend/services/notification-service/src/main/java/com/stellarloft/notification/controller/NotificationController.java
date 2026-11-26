package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.notification.vo.NotificationListResponse;
import com.stellarloft.notification.vo.ReadResultResponse;
import com.stellarloft.notification.vo.UnreadCountResponse;
import com.stellarloft.notification.service.NotificationService;
import com.stellarloft.notification.service.NotificationStreamService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 通知接口：列表 / 未读数 / 已读 / SSE 实时流。
 *
 * <p>SSE 是唯一不包 ApiResponse 的接口（响应体是事件流，不是一次性 JSON）：
 * 首个事件 `unread` 给出当前未读数，之后每条新通知是一个 `notification` 事件。
 * 鉴权只走 Authorization 头（禁止把 token 放查询参数，否则会进访问日志与浏览器历史）。
 */
@Slf4j
@Tag(name = "通知", description = "列表 / 未读数 / 已读 / SSE 实时推送")
@Validated
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final NotificationStreamService notificationStreamService;

    @Operation(summary = "通知列表", description = "需登录；created_at 倒序；unreadOnly=true 只看未读；附带未读总数")
    @GetMapping
    public ApiResponse<NotificationListResponse> list(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @RequestParam(name = "unreadOnly", defaultValue = "false") boolean unreadOnly,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(notificationService.list(currentUser.userId(), page, pageSize, unreadOnly));
    }

    @Operation(summary = "未读总数", description = "需登录；用于铃铛角标与轮询兜底")
    @GetMapping("/unread-count")
    public ApiResponse<UnreadCountResponse> unreadCount(@AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(new UnreadCountResponse(notificationService.countUnread(currentUser.userId())));
    }

    @Operation(summary = "单条标记已读", description = "需登录；重复标记也返回 200；他人通知 → 404")
    @PostMapping("/{id}/read")
    public ApiResponse<ReadResultResponse> read(@PathVariable("id") @Positive(message = "通知 ID 不合法") Long id,
                                                @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(notificationService.markRead(currentUser.userId(), id));
    }

    @Operation(summary = "全部标记已读", description = "需登录；只作用于当前用户的通知")
    @PostMapping("/read-all")
    public ApiResponse<ReadResultResponse> readAll(@AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(notificationService.markAllRead(currentUser.userId()));
    }

    @Operation(summary = "实时通知流（SSE）",
            description = "需登录；首个事件 unread，之后每条新通知一个 notification 事件，每 25 秒一个心跳注释行")
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(@AuthenticationPrincipal AuthPrincipal currentUser) {
        Long userId = currentUser.userId();
        // 建连时先把未读数算好，随首个事件一起下发
        SseEmitter emitter = notificationStreamService.register(userId, notificationService.countUnread(userId));
        return ResponseEntity.ok()
                // 关掉中间层（Nginx）的响应缓冲，否则推送会被攒着不发
                .header(HttpHeaders.CACHE_CONTROL, CacheControl.noCache().getHeaderValue())
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(emitter);
    }
}