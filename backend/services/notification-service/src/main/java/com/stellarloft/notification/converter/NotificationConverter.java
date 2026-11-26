package com.stellarloft.notification.converter;

import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.vo.NotificationResponse;

/** Notification 的 Entity ↔ VO 转换。 */
public final class NotificationConverter {

    private NotificationConverter() {
    }

    public static NotificationResponse toResponse(Notification row, UserBrief actor) {
        return new NotificationResponse(
                row.getId(),
                row.getType(),
                row.getContent(),
                actor == null ? null : new NotificationResponse.Actor(actor.id(), actor.nickname(), actor.avatarUrl()),
                row.getPostId(),
                row.getCommentId(),
                row.getQuestionId(),
                row.getAnswerId(),
                row.getAnswerCommentId(),
                row.getQuestionCommentId(),
                row.getDigestId(),
                row.getIsRead() != null && row.getIsRead() == 1,
                row.getCreatedAt());
    }
}
