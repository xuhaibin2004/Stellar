package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 通知列表：分页结构 + 当前未读数（一次请求同时满足列表与角标刷新）。
 *
 * <p>total / page / pageSize / unreadCount 必须是 JSON 数字，所以用 int 而不是 long
 * （全局 Jackson 规则会把 Long 序列化成字符串）。
 */
@Schema(description = "通知列表")
public record NotificationListResponse(

        @Schema(description = "当前页通知")
        List<NotificationResponse> list,

        @Schema(description = "总条数")
        int total,

        @Schema(description = "当前页码")
        int page,

        @Schema(description = "每页条数")
        int pageSize,

        @Schema(description = "未读总数（不受 unreadOnly 过滤影响）")
        int unreadCount
) {
}