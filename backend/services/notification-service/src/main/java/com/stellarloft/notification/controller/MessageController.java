package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.notification.dto.StartConversationRequest;
import com.stellarloft.notification.vo.StartConversationResponse;
import com.stellarloft.notification.vo.UnreadCountResponse;
import com.stellarloft.notification.service.MessageService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 私信消息接口（全部需登录）。
 */
@Tag(name = "私信消息", description = "发起会话（发第一条消息即建会话）/ 全站私信未读总数")
@Validated
@RestController
@RequestMapping("/api/messages")
@RequiredArgsConstructor
public class MessageController {

    private final MessageService messageService;

    @Operation(summary = "发起会话",
            description = "需登录；receiverId + content；已有会话直接复用；给自己发 400；对方封禁 409/20005")
    @PostMapping
    public ResponseEntity<ApiResponse<StartConversationResponse>> start(
            @Valid @RequestBody StartConversationRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        StartConversationResponse response =
                messageService.start(currentUser.userId(), request.receiverId(), request.content());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(response));
    }

    @Operation(summary = "全站私信未读总数", description = "需登录；各会话我这一侧计数之和")
    @GetMapping("/unread-count")
    public ApiResponse<UnreadCountResponse> unreadCount(@AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(new UnreadCountResponse(messageService.countUnread(currentUser.userId())));
    }
}