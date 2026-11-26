package com.stellarloft.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 在既有会话内发送消息的请求体。
 */
@Schema(description = "发送消息请求")
public record MessageSendRequest(

        @Schema(description = "纯文本内容（trim 后 1-1000 字）")
        @NotBlank(message = "私信内容不能为空")
        @Size(max = 1000, message = "私信最多 1000 个字符")
        String content
) {
}