package com.stellarloft.notification.service;

import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.notification.vo.NotificationResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEventProcessorTest {

    private final NotificationService notificationService = mock(NotificationService.class);
    private final NotificationStreamService streamService = mock(NotificationStreamService.class);
    private final NotificationMailClient mailClient = mock(NotificationMailClient.class);
    private final NotificationEventProcessor processor =
            new NotificationEventProcessor(notificationService, streamService, mailClient);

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

    private static NotificationResponse response(Long id, String type) {
        return new NotificationResponse(id, type, "content", null,
                null, null, null, null, null, null, null, false, LocalDateTime.now());
    }
}
