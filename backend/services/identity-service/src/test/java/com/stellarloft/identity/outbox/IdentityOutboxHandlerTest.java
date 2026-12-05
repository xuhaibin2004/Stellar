package com.stellarloft.identity.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.outbox.OutboxDispatchException;
import com.stellarloft.common.outbox.OutboxMessage;
import com.stellarloft.identity.client.AccountMailFeignApi;
import com.stellarloft.identity.client.ContentAccountFeignApi;
import com.stellarloft.identity.client.ModerationAuditFeignApi;
import com.stellarloft.identity.client.NotificationEventFeignApi;
import com.stellarloft.identity.client.NotificationStreamFeignApi;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import feign.FeignException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdentityOutboxHandlerTest {

    private final NotificationEventFeignApi notificationEventFeignApi = mock(NotificationEventFeignApi.class);
    private final NotificationStreamFeignApi notificationStreamFeignApi = mock(NotificationStreamFeignApi.class);
    private final ModerationAuditFeignApi moderationAuditFeignApi = mock(ModerationAuditFeignApi.class);
    private final AccountMailFeignApi mailApi = mock(AccountMailFeignApi.class);
    private final ContentAccountFeignApi contentAccountFeignApi = mock(ContentAccountFeignApi.class);
    private final UserService userService = mock(UserService.class);
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final IdentityOutboxHandler handler = new IdentityOutboxHandler(notificationEventFeignApi,
            notificationStreamFeignApi, moderationAuditFeignApi, mailApi, contentAccountFeignApi,
            userService, objectMapper);

    @Test
    void accountNoticeUsesPayloadDedupeKeyWithoutEmailOrLink() throws Exception {
        User user = new User();
        user.setId(7L);
        user.setEmail("a@b.com");
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(mailApi.sendAccountNotice(any())).thenReturn(ApiResponse.ok(MailEnqueueResult.queued(3L)));
        LocalDateTime occurredAt = LocalDateTime.of(2026, 11, 26, 1, 2, 3);
        String payload = objectMapper.writeValueAsString(
                new AccountNoticeOutbox.AccountNoticeEvent(7L, "TWO_FACTOR_ENABLED", occurredAt, "event-1"));

        handler.dispatch(message(payload));

        ArgumentCaptor<AccountNoticeMailRequest> captor = ArgumentCaptor.forClass(AccountNoticeMailRequest.class);
        verify(mailApi).sendAccountNotice(captor.capture());
        assertThat(captor.getValue().dedupeKey()).isEqualTo("event-1");
        assertThat(captor.getValue().toEmail()).isEqualTo("a@b.com");
        assertThat(payload).doesNotContain("link", "toEmail", "a@b.com");
    }

    @Test
    void mailRpcServerFailureIsRetryable() throws Exception {
        User user = new User();
        user.setEmail("a@b.com");
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        FeignException failure = mock(FeignException.class);
        when(failure.status()).thenReturn(503);
        when(mailApi.sendAccountNotice(any())).thenThrow(failure);
        String payload = objectMapper.writeValueAsString(new AccountNoticeOutbox.AccountNoticeEvent(
                7L, "FORCE_LOGOUT", LocalDateTime.now(), "event-2"));

        assertThatThrownBy(() -> handler.dispatch(message(payload)))
                .isInstanceOf(OutboxDispatchException.class)
                .satisfies(ex -> assertThat(((OutboxDispatchException) ex).isRetryable()).isTrue());
    }

    @Test
    void forceLogoutWithoutEmailIsSkippedNotBlocked() throws Exception {
        User user = new User();
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        String payload = objectMapper.writeValueAsString(new AccountNoticeOutbox.AccountNoticeEvent(
                7L, "FORCE_LOGOUT", LocalDateTime.now(), "event-3"));

        assertThatThrownBy(() -> handler.dispatch(message(payload)))
                .isInstanceOf(OutboxDispatchException.class)
                .satisfies(ex -> assertThat(((OutboxDispatchException) ex).isSkippable()).isTrue());
    }

    @Test
    void accountUnbannedNoticeIsWhitelistedAndForwarded() throws Exception {
        User user = new User();
        user.setId(7L);
        user.setEmail("a@b.com");
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(mailApi.sendAccountNotice(any())).thenReturn(ApiResponse.ok(MailEnqueueResult.queued(9L)));
        String payload = objectMapper.writeValueAsString(new AccountNoticeOutbox.AccountNoticeEvent(
                7L, "ACCOUNT_UNBANNED", LocalDateTime.now(), "unban-event"));

        handler.dispatch(message(payload));

        ArgumentCaptor<AccountNoticeMailRequest> captor = ArgumentCaptor.forClass(AccountNoticeMailRequest.class);
        verify(mailApi).sendAccountNotice(captor.capture());
        // 类型必须在白名单内，否则会被当成「载荷非法」永久失败，解封邮件永远发不出去
        assertThat(captor.getValue().noticeType()).isEqualTo("ACCOUNT_UNBANNED");
        assertThat(captor.getValue().userId()).isEqualTo(7L);
    }

    @Test
    void unknownAccountNoticeTypeStaysPermanentFailure() throws Exception {
        User user = new User();
        user.setId(7L);
        user.setEmail("a@b.com");
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        String payload = objectMapper.writeValueAsString(new AccountNoticeOutbox.AccountNoticeEvent(
                7L, "NOT_A_NOTICE", LocalDateTime.now(), "event-x"));

        assertThatThrownBy(() -> handler.dispatch(message(payload)))
                .isInstanceOf(OutboxDispatchException.class)
                .satisfies(ex -> assertThat(((OutboxDispatchException) ex).isRetryable()).isFalse());
    }

    private static OutboxMessage message(String payload) {
        OutboxMessage message = new OutboxMessage();
        message.setEventId("event-id");
        message.setTopic("ACCOUNT_NOTICE");
        message.setPayload(payload);
        return message;
    }
}
