package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.notification.service.ConversationDetail;
import com.stellarloft.notification.vo.ConversationHideResponse;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.ConversationReadResponse;
import com.stellarloft.notification.dto.MessageSendRequest;
import com.stellarloft.notification.vo.MessageView;
import com.stellarloft.notification.service.MessageService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 私信会话接口（全部需登录；会话与消息只对两位参与者可见，非参与者一律 404）。
 */
@Tag(name = "私信会话", description = "会话列表 / 会话详情（游标分页）/ 发送消息 / 标记已读 / 隐藏会话")
@Validated
@RestController
@RequestMapping("/api/conversations")
@RequiredArgsConstructor
public class ConversationController {

    private final MessageService messageService;

    @Operation(summary = "我的会话列表",
            description = "需登录；按本侧有效末条时间倒序（单向删末条后回退上一条可见摘要）；"
                    + "已被本侧隐藏的会话不返回；unreadCount 直接读计数器")
    @GetMapping
    public ApiResponse<PageResult<ConversationItem>> list(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(messageService.listConversations(currentUser.userId(), page, pageSize));
    }

    @Operation(summary = "会话详情 + 消息游标页",
            description = "需登录；消息按 id 倒序返回，用 nextBeforeId 作为下一页 beforeId；非参与者 404")
    @GetMapping("/{id}")
    public ApiResponse<ConversationDetail> detail(
            @PathVariable("id") @Positive(message = "会话 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "beforeId", required = false) @Positive(message = "beforeId 不合法") Long beforeId,
            @RequestParam(name = "pageSize", defaultValue = "30")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(messageService.getConversation(currentUser.userId(), id, beforeId, pageSize));
    }

    @Operation(summary = "会话消息列表（GET 别名）",
            description = "需登录；与 GET /{id} 返回一致的会话详情 + 消息游标页。"
                    + "历史原因是同路径的 POST /{id}/messages 是「发送消息」，读操作曾无处安放易踩 405，"
                    + "现补 GET 语义；非参与者 404")
    @GetMapping("/{id}/messages")
    public ApiResponse<ConversationDetail> messages(
            @PathVariable("id") @Positive(message = "会话 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "beforeId", required = false) @Positive(message = "beforeId 不合法") Long beforeId,
            @RequestParam(name = "pageSize", defaultValue = "30")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(messageService.getConversation(currentUser.userId(), id, beforeId, pageSize));
    }

    @Operation(summary = "在会话内发送消息",
            description = "需登录；纯文本 1-1000 字；禁言 403/10006；屏蔽双向 409/20005；频控 429/30002")
    @PostMapping("/{id}/messages")
    public ResponseEntity<ApiResponse<MessageView>> send(
            @PathVariable("id") @Positive(message = "会话 ID 不合法") Long id,
            @Valid @RequestBody MessageSendRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        MessageView view = messageService.send(currentUser.userId(), id, request.content());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    @Operation(summary = "标记会话已读",
            description = "需登录；幂等（无未读时 readCount=0）；返回全站私信未读总数")
    @PostMapping("/{id}/read")
    public ApiResponse<ConversationReadResponse> markRead(
            @PathVariable("id") @Positive(message = "会话 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(messageService.markRead(currentUser.userId(), id));
    }

    @Operation(summary = "隐藏会话（仅对自己生效）",
            description = "需登录；clearHistory=true（默认）同时推进清屏水位（老历史对本人永久隐藏）；"
                    + "两种模式均清零我方本会话未读并推送 message_unread SSE 帧（仅推给操作者）；"
                    + "对方发新消息或本人再次发送时自动重新浮出，但清屏水位保留、老历史不回潮；"
                    + "拉黑状态不拦截隐藏；非参与者或不存在 404/20004")
    @DeleteMapping("/{id}")
    public ApiResponse<ConversationHideResponse> hide(
            @PathVariable("id") @Positive(message = "会话 ID 不合法") Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestParam(name = "clearHistory", defaultValue = "true") boolean clearHistory) {
        return ApiResponse.ok(messageService.hideConversation(currentUser.userId(), id, clearHistory));
    }
}