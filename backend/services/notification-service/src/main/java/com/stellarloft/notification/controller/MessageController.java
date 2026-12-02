package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.notification.dto.StartConversationRequest;
import com.stellarloft.notification.vo.MessageDeleteResponse;
import com.stellarloft.notification.vo.MessageView;
import com.stellarloft.notification.vo.StartConversationResponse;
import com.stellarloft.notification.vo.UnreadCountResponse;
import com.stellarloft.notification.service.MessageService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 私信消息接口（全部需登录；消息只对两位参与者可见，非参与者一律 404）。
 */
@Tag(name = "私信消息", description = "发起会话（发第一条消息即建会话）/ 撤回 / 单向删除 / 全站私信未读总数")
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

    @Operation(summary = "撤回自己发送的消息",
            description = "需登录；发送后 120 秒内（可配置 stellar.message.recall-window-seconds）；双向生效："
                    + "双方视图 content 置空、原未读消息同步扣减接收者未读并推送 message_recalled SSE 帧；"
                    + "非本人发送 403/10004；超窗 / 已撤回 / 已被管理员删除 409/20005；非参与者或本人已单向删 404/20004")
    @PostMapping("/{id}/recall")
    public ApiResponse<MessageView> recall(
            @PathVariable("id") @Positive(message = "消息 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(messageService.recall(currentUser.userId(), id));
    }

    @Operation(summary = "单向删除消息（仅对自己隐藏）",
            description = "需登录；会话双方参与者均可操作任意历史消息（无论是否超撤回窗、对方是否已读）；"
                    + "仅影响操作方自己的视图，对方视图/未读/预览与举报取证零影响；"
                    + "本人未读消息同步标已读并扣减己方未读；非参与者、不存在或本人已删过 404/20004")
    @DeleteMapping("/{id}")
    public ApiResponse<MessageDeleteResponse> deleteForUser(
            @PathVariable("id") @Positive(message = "消息 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(messageService.deleteForUser(currentUser.userId(), id));
    }

    @Operation(summary = "全站私信未读总数", description = "需登录；各会话我这一侧计数之和")
    @GetMapping("/unread-count")
    public ApiResponse<UnreadCountResponse> unreadCount(@AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(new UnreadCountResponse(messageService.countUnread(currentUser.userId())));
    }
}