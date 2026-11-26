package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 标记已读结果：readCount 为本次实际置为已读的条数，unreadCount 为当前用户全站私信未读总数。
 * 已读是幂等的：没有未读时 readCount=0，仍返回 200。
 */
@Schema(description = "标记已读结果")
public record ConversationReadResponse(

        @Schema(description = "本次实际标记已读的条数")
        Integer readCount,

        @Schema(description = "当前用户全站私信未读总数")
        Integer unreadCount
) {
}