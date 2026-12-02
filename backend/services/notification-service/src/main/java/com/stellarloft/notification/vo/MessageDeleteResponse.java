package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单向删除消息结果：携带删除后未读计数，方便前端同步角标、避免再发一次未读查询。
 */
@Schema(description = "单向删除消息结果（仅对操作方隐藏，对方无感知）")
public record MessageDeleteResponse(

        @Schema(description = "是否删除成功")
        boolean deleted,

        @Schema(description = "本会话我这一侧的未读数（删掉本人未读消息时已同步扣减）")
        int conversationUnreadCount,

        @Schema(description = "全站私信未读总数")
        int totalUnreadCount
) {
}
