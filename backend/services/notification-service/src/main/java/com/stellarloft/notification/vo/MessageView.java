package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 消息视图：已删除消息返回 isDeleted=true 且 content 为空串（占位由前端渲染）。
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

        @Schema(description = "纯文本内容；已删除消息为空串")
        String content,

        @Schema(description = "是否已被管理员删除（前端渲染占位文案）")
        Boolean isDeleted,

        @Schema(description = "发送时间")
        LocalDateTime createdAt
) {
}