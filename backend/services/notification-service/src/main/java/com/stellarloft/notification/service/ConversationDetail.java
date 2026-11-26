package com.stellarloft.notification.service;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.MessageView;

/**
 * 会话详情：会话信息 + 消息游标页（接口返回按 id 倒序，前端渲染时反转）。
 */
@Schema(description = "会话详情")
public record ConversationDetail(

        @Schema(description = "会话信息")
        ConversationItem conversation,

        @Schema(description = "消息列表（按 id 倒序）")
        List<MessageView> messages,

        @Schema(description = "是否还有更早的消息")
        boolean hasMore,

        @Schema(description = "下一页游标（返回列表最后一条的 id；没有更多为 null）", nullable = true)
        Long nextBeforeId
) {
}
