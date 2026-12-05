package com.stellarloft.content.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.outbox.OutboxDispatchException;
import com.stellarloft.common.outbox.OutboxHandler;
import com.stellarloft.common.outbox.OutboxMessage;
import com.stellarloft.content.client.IdentityCommandFeignApi;
import com.stellarloft.content.client.ModerationAuditFeignApi;
import com.stellarloft.content.client.NotificationEventFeignApi;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import com.stellarloft.moderation.api.AuditRecordRequest;
import com.stellarloft.notification.api.NotificationEventEnvelope;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * content 生产 Outbox 的分发器。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentOutboxHandler implements OutboxHandler {

    private final IdentityCommandFeignApi identityCommandFeignApi;
    private final NotificationEventFeignApi notificationEventFeignApi;
    private final ModerationAuditFeignApi moderationAuditFeignApi;
    private final ObjectMapper objectMapper;

    @Override
    public void dispatch(OutboxMessage message) {
        try {
            switch (message.getTopic()) {
                case "IDENTITY_COMMAND" -> dispatchIdentityCommand(message);
                case "NOTIFICATION_EVENT" -> dispatchNotification(message);
                case "MODERATION_AUDIT" -> dispatchAudit(message);
                default -> throw OutboxDispatchException.permanent("未知 Outbox topic: " + message.getTopic());
            }
        } catch (FeignException e) {
            throw classify(e);
        }
    }

    private void dispatchIdentityCommand(OutboxMessage message) {
        String eventId = message.getEventId();
        String payload = message.getPayload();
        switch (message.getEventType()) {
            case "AdjustPostCount" -> {
                var c = read(payload, UserInteractionSyncEvent.AdjustPostCount.class);
                unwrap(identityCommandFeignApi.adjustPostCount(eventId, c.userId(), c.delta()));
            }
            case "AdjustLikeReceivedCount" -> {
                var c = read(payload, UserInteractionSyncEvent.AdjustLikeReceivedCount.class);
                unwrap(identityCommandFeignApi.adjustLikeReceivedCount(eventId, c.userId(), c.delta()));
            }
            case "AdjustAnswerCount" -> {
                var c = read(payload, UserInteractionSyncEvent.AdjustAnswerCount.class);
                unwrap(identityCommandFeignApi.adjustAnswerCount(eventId, c.userId(), c.delta()));
            }
            case "AdjustQuestionCount" -> {
                var c = read(payload, UserInteractionSyncEvent.AdjustQuestionCount.class);
                unwrap(identityCommandFeignApi.adjustQuestionCount(eventId, c.userId(), c.delta()));
            }
            case "AdjustAcceptedAnswerCount" -> {
                var c = read(payload, UserInteractionSyncEvent.AdjustAcceptedAnswerCount.class);
                unwrap(identityCommandFeignApi.adjustAcceptedAnswerCount(eventId, c.userId(), c.delta()));
            }
            case "AdjustReputation" -> {
                var c = read(payload, UserInteractionSyncEvent.AdjustReputation.class);
                unwrap(identityCommandFeignApi.adjustReputation(eventId, c.userId(),
                        c.action().name(), c.targetType(), c.targetId()));
            }
            case "RevokePostInteractions" -> {
                var c = read(payload, UserInteractionSyncEvent.RevokePostInteractions.class);
                unwrap(identityCommandFeignApi.revokePostInteractions(eventId, c.authorId(),
                        c.postId(), c.likeCount(), c.favoriteCount()));
            }
            case "RevokeAnswerInteractions" -> {
                var c = read(payload, UserInteractionSyncEvent.RevokeAnswerInteractions.class);
                unwrap(identityCommandFeignApi.revokeAnswerInteractions(eventId, c.authorId(),
                        c.answerId(), c.upvoteCount()));
            }
            case "AwardBadge" -> {
                var c = read(payload, UserInteractionSyncEvent.AwardBadge.class);
                unwrap(identityCommandFeignApi.awardBadge(eventId, c.userId(), c.badgeCode()));
            }
            default -> throw OutboxDispatchException.permanent(
                    "未知 identity 命令: " + message.getEventType());
        }
    }

    private void dispatchNotification(OutboxMessage message) {
        ApiResponse<Boolean> response = notificationEventFeignApi.forward(
                new NotificationEventEnvelope(message.getEventId(), message.getEventType(), message.getPayload()));
        if (response == null || response.code() != ErrorCode.SUCCESS.getCode()) {
            throw OutboxDispatchException.permanent("通知事件未受理: " + describe(response));
        }
        if (!Boolean.TRUE.equals(response.data())) {
            throw OutboxDispatchException.permanent("通知事件被忽略（类型未知或载荷非法）");
        }
    }

    private void dispatchAudit(OutboxMessage message) {
        AuditRecordRequest request = read(message.getPayload(), AuditRecordRequest.class);
        unwrap(moderationAuditFeignApi.recordAudit(message.getEventId(), request));
    }

    private <T> T read(String payload, Class<T> type) {
        try {
            return objectMapper.readValue(payload, type);
        } catch (Exception e) {
            throw OutboxDispatchException.permanent("Outbox 载荷反序列化失败: " + e.getMessage());
        }
    }

    private static void unwrap(ApiResponse<?> response) {
        if (response == null) {
            throw OutboxDispatchException.retryable("下游返回空响应");
        }
        if (response.code() == ErrorCode.SUCCESS.getCode()) {
            return;
        }
        if (response.code() == ErrorCode.NOT_FOUND.getCode()) {
            throw OutboxDispatchException.skip("下游目标不存在，跳过: " + response.message());
        }
        throw OutboxDispatchException.permanent("下游业务失败: " + describe(response));
    }

    private static String describe(ApiResponse<?> response) {
        return response == null ? "null" : response.code() + "/" + response.message();
    }

    private static OutboxDispatchException classify(FeignException e) {
        int status = e.status();
        if (status == 429 || status == 0 || status >= 500) {
            return OutboxDispatchException.retryable("下游暂不可用: status=" + status);
        }
        return OutboxDispatchException.permanent("下游拒绝请求: status=" + status);
    }
}
