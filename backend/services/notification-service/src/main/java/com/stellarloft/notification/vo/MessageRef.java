package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 消息引用（举报快照 / 管理端引用）：不直接暴露给普通接口，仅供 moderation 模块组装快照。
 */
@Schema(description = "消息引用")
public record MessageRef(

        @Schema(description = "消息 ID（字符串形式）")
        Long id,

        @Schema(description = "会话 ID（存入举报 context_id，后台不提供跳转）")
        Long conversationId,

        @Schema(description = "发送者用户 ID")
        Long senderId,

        @Schema(description = "接收者用户 ID")
        Long receiverId,

        @Schema(description = "消息状态 NORMAL / DELETED")
        String status,

        @Schema(description = "消息原文（举报快照由 moderation 截断到 80 字）")
        String excerpt
) {
}