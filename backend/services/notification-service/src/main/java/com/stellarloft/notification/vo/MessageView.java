package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 消息视图：已删除（管理员 DELETED）与已撤回（RECALLED）消息一律返回 content 为空串
 * （占位由前端渲染），原文绝不外泄；原文仅在服务端保留供审计。
 */
@Schema(description = "私信消息")
public record MessageView(

        @Schema(description = "消息 ID（字符串形式）")
        Long id,

        @Schema(description = "会话 ID")
        Long conversationId,

        @Schema(description = "发送者用户 ID")
        Long senderId,

        @Schema(description = "接收者用户 ID")
        Long receiverId,

        @Schema(description = "纯文本内容；已删除或已撤回的消息为空串")
        String content,

        @Schema(description = "是否已被管理员删除（前端渲染占位文案）")
        Boolean isDeleted,

        @Schema(description = "消息状态：NORMAL / RECALLED（发送者撤回） / DELETED（管理员删除）")
        String status,

        @Schema(description = "是否已被发送者撤回（前端按 senderId 渲染「你/对方撤回了一条消息」）")
        Boolean isRecalled,

        @Schema(description = "撤回时间；未撤回为 null")
        LocalDateTime recalledAt,

        @Schema(description = "发送时间")
        LocalDateTime createdAt
) {
}
