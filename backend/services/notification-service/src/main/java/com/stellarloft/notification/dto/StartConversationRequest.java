package com.stellarloft.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 发起会话（从个人主页「发私信」发第一条消息）的请求体；已有会话直接复用。
 */
@Schema(description = "发起会话请求")
public record StartConversationRequest(

        @Schema(description = "接收者用户 ID（字符串形式）")
        @NotNull(message = "接收者不能为空")
        Long receiverId,

        @Schema(description = "纯文本内容（trim 后 1-1000 字）")
        @NotBlank(message = "私信内容不能为空")
        @Size(max = 1000, message = "私信最多 1000 个字符")
        String content
) {
}