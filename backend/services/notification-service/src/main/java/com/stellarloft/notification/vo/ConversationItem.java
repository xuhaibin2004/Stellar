package com.stellarloft.notification.vo;

import com.stellarloft.identity.api.UserBrief;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 会话列表项（peer 走批量组装，禁止 N+1）。
 */
@Schema(description = "会话列表项")
public record ConversationItem(

        @Schema(description = "会话 ID（字符串形式）")
        Long id,

        @Schema(description = "对方（不含 email/phone/status）")
        UserBrief peer,

        @Schema(description = "最后消息摘要（60 字以内；最后一条被管理员删除时为占位文案）")
        String lastMessagePreview,

        @Schema(description = "最后消息时间")
        LocalDateTime lastMessageAt,

        @Schema(description = "我这一侧的未读数")
        Integer unreadCount,

        @Schema(description = "会话创建时间")
        LocalDateTime createdAt,

        @Schema(description = "当前我方视图末条消息状态（NORMAL / RECALLED / DELETED；清屏或删空后为 null）",
                nullable = true)
        String lastMessageStatus,

        @Schema(description = "当前我方视图末条消息发送者 ID（本侧覆写视图下未知时为 null）", nullable = true)
        Long lastMessageSenderId
) {
}