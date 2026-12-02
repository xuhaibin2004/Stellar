package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 隐藏会话结果：clearHistory=true 时同时推进清屏水位并清零我方未读。
 */
@Schema(description = "隐藏会话结果（仅对操作方生效；对方发新消息后自动重新浮出）")
public record ConversationHideResponse(

        @Schema(description = "是否已隐藏")
        boolean hidden,

        @Schema(description = "是否已推进清屏水位（clearHistory 参数回显）")
        boolean cleared,

        @Schema(description = "全站私信未读总数（隐藏已同步清零本会话我方未读）")
        int totalUnreadCount
) {
}
