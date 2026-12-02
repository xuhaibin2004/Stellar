package com.stellarloft.notification.service;

import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.notification.api.NotificationEventTypes;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.notification.vo.NotificationResponse;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationEventProcessorTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** 固定时钟：弹窗过期判定不再依赖真实系统时间（顺带消除相对 now() 构造时间戳的竞态） */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 12, 0);
    private static final Clock CLOCK = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);

    private final NotificationService notificationService = mock(NotificationService.class);
    private final NotificationStreamService streamService = mock(NotificationStreamService.class);
    private final NotificationMailClient mailClient = mock(NotificationMailClient.class);
    private final NotificationEventProcessor processor =
            new NotificationEventProcessor(notificationService, streamService, mailClient, CLOCK);

    @Test
    void commentEventPushesSseAndEnqueuesMailAfterCommitBoundary() {
        CommentCreatedEvent event = new CommentCreatedEvent(1L, "title", 2L, 3L, 4L, false);
        NotificationResponse created = response(10L, "COMMENT_POST");
        when(notificationService.onCommentCreated(event)).thenReturn(created);
        when(notificationService.countUnread(2L)).thenReturn(5);

        processor.process("COMMENT_CREATED", event);

        verify(streamService).push(2L, created, 5);
        verify(mailClient).enqueue(any());
    }

    @Test
    void likeEventDoesNotSendMailButStillPushesSse() {
        PostLikedEvent event = new PostLikedEvent(1L, "title", 2L, 3L);
        NotificationResponse created = response(11L, "LIKE_POST");
        when(notificationService.onPostLiked(event)).thenReturn(created);
        when(notificationService.countUnread(2L)).thenReturn(1);

        processor.process("POST_LIKED", event);

        verify(streamService).push(2L, created, 1);
        verify(mailClient, never()).enqueue(any());
    }

    @Test
    void unknownTypeFailsSoOutboxRetriesOrMarksPermanent() {
        assertThatThrownBy(() -> processor.process("UNKNOWN", new Object()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unbannedEventPushesSseButNoMailBecauseAccountMailOwnsThatChannel() {
        AccountPunishmentLiftedEvent event =
                new AccountPunishmentLiftedEvent(2L, true, true, LocalDateTime.now());
        NotificationResponse created = response(12L, "ACCOUNT_UNBANNED");
        when(notificationService.onAccountPunishmentLifted(event)).thenReturn(created);
        when(notificationService.countUnread(2L)).thenReturn(3);

        processor.process("ACCOUNT_UNBANNED", event);

        verify(streamService).push(2L, created, 3);
        // NotificationEmailMapper 对 ACCOUNT_UNBANNED 返回 null：解封邮件由 identity 走
        // 账号安全通道单独发，这里再发一次就是双发
        verify(mailClient, never()).enqueue(any());
    }

    @Test
    void unmutedEventAlsoPushesSseOnly() {
        AccountPunishmentLiftedEvent event =
                new AccountPunishmentLiftedEvent(2L, false, true, LocalDateTime.now());
        NotificationResponse created = response(13L, "ACCOUNT_UNMUTED");
        when(notificationService.onAccountPunishmentLifted(event)).thenReturn(created);
        when(notificationService.countUnread(2L)).thenReturn(1);

        processor.process("ACCOUNT_UNMUTED", event);

        verify(streamService).push(2L, created, 1);
        verify(mailClient, never()).enqueue(any());
    }

    @Test
    void userBlockedRefreshesUnreadSseForAffectedRecipientsWithoutMail() {
        UserBlockedEvent event = new UserBlockedEvent(1L, 2L);
        when(notificationService.onUserBlocked(event)).thenReturn(List.of(1L, 2L));
        when(notificationService.countUnread(1L)).thenReturn(3);
        when(notificationService.countUnread(2L)).thenReturn(0);

        processor.process(NotificationEventTypes.USER_BLOCKED, event);

        verify(streamService).push(1L, "unread", Map.of("count", 3));
        verify(streamService).push(2L, "unread", Map.of("count", 0));
        verify(mailClient, never()).enqueue(any());
    }

    @Test
    void userBlockedWithNoAffectedRecipientsPushesNothing() {
        UserBlockedEvent event = new UserBlockedEvent(1L, 2L);
        when(notificationService.onUserBlocked(event)).thenReturn(List.of());

        processor.process(NotificationEventTypes.USER_BLOCKED, event);

        verifyNoInteractions(streamService);
        verify(mailClient, never()).enqueue(any());
    }

    @Test
    void announcementPopupBroadcastsSiteWideWithoutWritingNotificationOrMail() {
        // 单测无活动事务，AfterCommitExecutor.run 直接同步执行，可立即断言
        AnnouncementPopupEvent event = new AnnouncementPopupEvent(1L, "维护公告", "摘要", "# 正文",
                "IMPORTANT", false, NOW.minusMinutes(1), null);

        processor.process(NotificationEventTypes.ANNOUNCEMENT_POPUP, event);

        verify(streamService).broadcast("announcement_popup", event);
        verifyNoInteractions(notificationService);
        verify(mailClient, never()).enqueue(any());
    }

    @Test
    void expiredAnnouncementPopupIsSkippedWithoutBroadcast() {
        AnnouncementPopupEvent event = new AnnouncementPopupEvent(1L, "维护公告", "摘要", "# 正文",
                "IMPORTANT", false, NOW.minusMinutes(5), NOW.minusSeconds(60));

        processor.process(NotificationEventTypes.ANNOUNCEMENT_POPUP, event);

        verifyNoInteractions(streamService);
        verifyNoInteractions(notificationService);
    }

    @Test
    void futureAnnouncementPopupStillBroadcasts() {
        AnnouncementPopupEvent event = new AnnouncementPopupEvent(1L, "维护公告", "摘要", "# 正文",
                "IMPORTANT", false, NOW.minusMinutes(1), NOW.plusMinutes(30));

        processor.process(NotificationEventTypes.ANNOUNCEMENT_POPUP, event);

        verify(streamService).broadcast("announcement_popup", event);
        verifyNoInteractions(notificationService);
        verify(mailClient, never()).enqueue(any());
    }

    private static NotificationResponse response(Long id, String type) {
        return new NotificationResponse(id, type, "content", null,
                null, null, null, null, null, null, null, false, LocalDateTime.now());
    }
}
