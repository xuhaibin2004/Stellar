package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 发起会话结果：会话与第一条消息在同一事务创建。
 */
@Schema(description = "发起会话结果")
public record StartConversationResponse(

        @Schema(description = "会话 ID（字符串形式，前端跳 /messages/{id}）")
        Long conversationId,

        @Schema(description = "第一条消息")
        MessageView message
) {
}