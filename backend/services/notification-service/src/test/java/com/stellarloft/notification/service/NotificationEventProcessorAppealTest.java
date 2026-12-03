package com.stellarloft.notification.service;

import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailTriggerDto;
import com.stellarloft.notification.api.NotificationEventTypes;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.vo.NotificationResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 申诉结果通知的消费编排（{@link NotificationEventProcessor}）。
 *
 * <p>核心红线：<b>封禁申诉</b>走 I2 事务性账号邮件（绕过邮件偏好，封禁用户才能收到），
 * 且<b>绝不能</b>同时走 I3 通知邮件（会双发）；非封禁申诉走 I3 {@code SECURITY}。
 */
class NotificationEventProcessorAppealTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 3, 1, 12, 0);
    private static final Clock CLOCK = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);

    private final NotificationService notificationService = mock(NotificationService.class);
    private final NotificationStreamService streamService = mock(NotificationStreamService.class);
    private final NotificationMailClient mailClient = mock(NotificationMailClient.class);
    private final NotificationEventProcessor processor =
            new NotificationEventProcessor(notificationService, streamService, mailClient, CLOCK);

    private static NotificationResponse response() {
        return new NotificationResponse(900L, Notification.TYPE_APPEAL_RESOLVED, "你的申诉已通过",
                null, null, null, null, null, null, null, null, false, NOW);
    }

    private static AppealResolvedEvent event(String appealType, boolean approved, String restoration) {
        return new AppealResolvedEvent(88L, 1L, 2L, appealType, "POST", 100L, null, "标题",
                approved, "备注", restoration);
    }

    @Test
    void banAppealUsesTransactionalAccountNoticeAndNeverDuplicatesI3Mail() {
        AppealResolvedEvent event = event("USER_BAN", true, "RESTORED");
        when(notificationService.onAppealResolved(event)).thenReturn(response());
        when(notificationService.countUnread(1L)).thenReturn(1);

        processor.process(NotificationEventTypes.APPEAL_RESOLVED, event);

        // 站内信 + SSE 始终有
        verify(streamService).push(1L, response(), 1);
        // I2 事务性通道
        ArgumentCaptor<AccountNoticeMailRequest> captor =
                ArgumentCaptor.forClass(AccountNoticeMailRequest.class);
        verify(mailClient).sendAccountNotice(captor.capture());
        AccountNoticeMailRequest request = captor.getValue();
        assertThat(request.noticeType()).isEqualTo(AccountNoticeMailRequest.NOTICE_TYPE_APPEAL_RESOLVED);
        assertThat(request.userId()).isEqualTo(1L);
        // 契约：toEmail/newEmail 刻意传 null（AppealResolvedEvent / UserBrief 不含邮箱，
        // 避免把收件地址塞进事件载荷）。下游 mail-service 按 userId 查 t_user.email 兜底。
        // 若这里改成非 null，必须同步确认事件契约新增邮箱字段并评估隐私影响。
        assertThat(request.toEmail()).isNull();
        assertThat(request.newEmail()).isNull();
        assertThat(request.appealApproved()).isTrue();
        assertThat(request.appealHandleNote()).isEqualTo("备注");
        assertThat(request.dedupeKey()).isEqualTo("APPEAL:88");
        // 防双发：绝不走 I3
        verify(mailClient, never()).enqueue(any());
    }

    @Test
    void nonBanAppealUsesSecurityNotificationMailOnly() {
        AppealResolvedEvent event = event("CONTENT_HIDE", true, "RESTORED");
        when(notificationService.onAppealResolved(event)).thenReturn(response());
        when(notificationService.countUnread(1L)).thenReturn(1);

        processor.process(NotificationEventTypes.APPEAL_RESOLVED, event);

        ArgumentCaptor<MailTriggerDto> captor = ArgumentCaptor.forClass(MailTriggerDto.class);
        verify(mailClient).enqueue(captor.capture());
        assertThat(captor.getValue().category()).isEqualTo(MailCategoryRef.SECURITY);
        assertThat(captor.getValue().linkPath()).isEqualTo("/appeals/mine");
        verify(mailClient, never()).sendAccountNotice(any());
    }

    @Test
    void skippedNotificationPushesAndMailsNothing() {
        AppealResolvedEvent event = event("USER_MUTE", false, "NONE");
        when(notificationService.onAppealResolved(event)).thenReturn(null);

        processor.process(NotificationEventTypes.APPEAL_RESOLVED, event);

        verify(streamService, never()).push(anyLong(), any(NotificationResponse.class), anyInt());
        verify(mailClient, never()).enqueue(any());
        verify(mailClient, never()).sendAccountNotice(any());
    }

    @Test
    void accountNoticeFailureIsSwallowedSoOutboxDoesNotRetryWholeEvent() {
        AppealResolvedEvent event = event("USER_BAN", false, "NONE");
        when(notificationService.onAppealResolved(event)).thenReturn(response());
        when(notificationService.countUnread(1L)).thenReturn(0);
        when(mailClient.sendAccountNotice(any())).thenThrow(new IllegalStateException("mail down"));

        assertThatCode(() -> processor.process(NotificationEventTypes.APPEAL_RESOLVED, event))
                .doesNotThrowAnyException();
        verify(streamService).push(1L, response(), 0);
    }

    @Test
    void unknownTypeStillFailsSoOutboxMarksPermanentFailure() {
        // 回归：APPEAL_RESOLVED 分支加对了，default 抛错的语义不能被改掉
        assertThatThrownBy(() -> processor.process("NOT_A_TYPE", new Object()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
