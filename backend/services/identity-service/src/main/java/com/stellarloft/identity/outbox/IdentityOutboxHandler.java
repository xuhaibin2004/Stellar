package com.stellarloft.identity.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.outbox.OutboxDispatchException;
import com.stellarloft.common.outbox.OutboxHandler;
import com.stellarloft.common.outbox.OutboxMessage;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.client.AccountMailFeignApi;
import com.stellarloft.identity.client.ContentAccountFeignApi;
import com.stellarloft.identity.client.ModerationAuditFeignApi;
import com.stellarloft.identity.client.NotificationEventFeignApi;
import com.stellarloft.identity.client.NotificationStreamFeignApi;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.event.UserSessionsRevokedEvent;
import com.stellarloft.identity.outbox.AccountNoticeOutbox.AccountNoticeEvent;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.moderation.api.AuditRecordRequest;
import com.stellarloft.notification.api.NotificationEventEnvelope;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Set;

/**
 * identity 生产 Outbox 的分发器。
 */
@Component
@RequiredArgsConstructor
public class IdentityOutboxHandler implements OutboxHandler {

    private static final Set<String> ACCOUNT_NOTICE_TYPES = Set.of(
            "TWO_FACTOR_ENABLED", "TWO_FACTOR_DISABLED", "RECOVERY_CODES_REGENERATED",
            "TWO_FACTOR_RESET_BY_ADMIN", "TWO_FACTOR_REQUIRED_BY_ADMIN", "FORCE_LOGOUT",
            // 到期自动解封的唤醒邮件：封禁期间用户无法登录看站内信，只有邮件能触达
            "ACCOUNT_UNBANNED");

    private final NotificationEventFeignApi notificationEventFeignApi;
    private final NotificationStreamFeignApi notificationStreamFeignApi;
    private final ModerationAuditFeignApi moderationAuditFeignApi;
    private final AccountMailFeignApi accountMailFeignApi;
    private final ContentAccountFeignApi contentAccountFeignApi;
    private final UserService userService;
    private final ObjectMapper objectMapper;

    @Override
    public void dispatch(OutboxMessage message) {
        try {
            switch (message.getTopic()) {
                case "NOTIFICATION_EVENT" -> dispatchNotification(message);
                case "SSE_DISCONNECT" -> dispatchSseDisconnect(message);
                case "MODERATION_AUDIT" -> dispatchAudit(message);
                case "ACCOUNT_NOTICE" -> dispatchAccountNotice(message);
                case "USER_PROJECTION_SYNC" -> dispatchUserProjection(message);
                default -> throw OutboxDispatchException.permanent("未知 Outbox topic: " + message.getTopic());
            }
        } catch (FeignException e) {
            throw classify(e);
        }
    }

    private void dispatchNotification(OutboxMessage message) {
        ApiResponse<Boolean> response = notificationEventFeignApi.forward(
                new NotificationEventEnvelope(message.getEventId(), message.getEventType(), message.getPayload()));
        if (response == null || response.code() != ErrorCode.SUCCESS.getCode()) {
            throw OutboxDispatchException.permanent("通知事件未受理: "
                    + (response == null ? "null" : response.code() + "/" + response.message()));
        }
        if (!Boolean.TRUE.equals(response.data())) {
            throw OutboxDispatchException.permanent("通知事件被忽略（类型未知或载荷非法）");
        }
    }

    private void dispatchSseDisconnect(OutboxMessage message) {
        UserSessionsRevokedEvent event = read(message.getPayload(), UserSessionsRevokedEvent.class);
        unwrap(notificationStreamFeignApi.disconnect(event.userId()));
    }

    private void dispatchAudit(OutboxMessage message) {
        AuditRecordRequest request = read(message.getPayload(), AuditRecordRequest.class);
        unwrap(moderationAuditFeignApi.recordAudit(message.getEventId(), request));
    }

    private void dispatchUserProjection(OutboxMessage message) {
        UserProfileSyncedEvent event = read(message.getPayload(), UserProfileSyncedEvent.class);
        if (event.userId() == null || event.version() <= 0 || event.status() == null) {
            throw OutboxDispatchException.permanent("用户投影载荷非法");
        }
        unwrap(contentAccountFeignApi.syncUserProjection(message.getEventId(), event));
    }

    private void dispatchAccountNotice(OutboxMessage message) {
        AccountNoticeEvent event = read(message.getPayload(), AccountNoticeEvent.class);
        if (event.userId() == null || !ACCOUNT_NOTICE_TYPES.contains(event.noticeType())
                || event.occurredAt() == null || !StringUtils.hasText(event.dedupeKey())) {
            throw OutboxDispatchException.permanent("账号通知载荷非法");
        }
        User user = userService.findById(event.userId()).orElse(null);
        if (user == null || !StringUtils.hasText(user.getEmail())) {
            throw OutboxDispatchException.skip("账号不存在或未绑定邮箱，跳过账号通知");
        }
        AccountNoticeMailRequest request = new AccountNoticeMailRequest(event.noticeType(), event.userId(),
                user.getEmail(), null, event.occurredAt(), event.dedupeKey());
        ApiResponse<MailEnqueueResult> response = accountMailFeignApi.sendAccountNotice(request);
        if (response == null) {
            throw OutboxDispatchException.retryable("邮件服务返回空响应");
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            String reason = "邮件服务业务失败: " + response.code() + "/" + response.message();
            if (response.code() == ErrorCode.INTERNAL_ERROR.getCode()
                    || response.code() == ErrorCode.TOO_MANY_REQUESTS.getCode()) {
                throw OutboxDispatchException.retryable(reason);
            }
            throw OutboxDispatchException.permanent(reason);
        }
        MailEnqueueResult result = response.data();
        if (result == null || !("QUEUED".equals(result.status()) || "SKIPPED".equals(result.status()))) {
            throw OutboxDispatchException.retryable("邮件服务未返回有效入队结果");
        }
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
        throw OutboxDispatchException.permanent("下游业务失败: "
                + response.code() + "/" + response.message());
    }

    private static OutboxDispatchException classify(FeignException e) {
        int status = e.status();
        if (status == 429 || status == 0 || status >= 500) {
            return OutboxDispatchException.retryable("下游暂不可用: status=" + status);
        }
        return OutboxDispatchException.permanent("下游拒绝请求: status=" + status);
    }
}
