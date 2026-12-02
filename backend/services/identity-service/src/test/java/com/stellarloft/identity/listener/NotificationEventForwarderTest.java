package com.stellarloft.identity.listener;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.identity.event.UserSessionsRevokedEvent;
import com.stellarloft.notification.api.NotificationEventTypes;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEventForwarderTest {

    private final OutboxWriter outboxWriter = mock(OutboxWriter.class);
    private final NotificationEventForwarder forwarder = new NotificationEventForwarder(outboxWriter);

    @Test
    void recordsFollowedAndBadgeEvents() {
        forwarder.onUserFollowed(new UserFollowedEvent(1L, 2L));
        forwarder.onBadgeAwarded(new BadgeAwardedEvent(2L, "FIRST_FOLLOWER", "初次关注", "🎉"));

        ArgumentCaptor<Object> payloads = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter, times(2)).append(any(), any(), any(), any(), payloads.capture());
        assertThat(payloads.getAllValues()).hasSize(2);
        assertThat(payloads.getAllValues().get(0)).isInstanceOf(UserFollowedEvent.class);
        assertThat(payloads.getAllValues().get(1)).isInstanceOf(BadgeAwardedEvent.class);
    }

    @Test
    void recordsSseDisconnectRow() {
        forwarder.onUserSessionsRevoked(new UserSessionsRevokedEvent(9L, "ALL"));

        verify(outboxWriter).append("identity", "SSE_DISCONNECT", "SSE_DISCONNECT",
                "user:9", new UserSessionsRevokedEvent(9L, "ALL"));
    }

    @Test
    void recordsUserBlockedEvent() {
        UserBlockedEvent event = new UserBlockedEvent(9L, 3L);

        forwarder.onUserBlocked(event);

        verify(outboxWriter).append("identity", "NOTIFICATION_EVENT",
                NotificationEventTypes.USER_BLOCKED, "notif:user:9", event);
    }

    @Test
    void outboxFailurePropagates() {
        when(outboxWriter.append(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> forwarder.onUserFollowed(new UserFollowedEvent(1L, 2L)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void punishmentLiftedMapsToDistinctEventTypesOnTheSameAggregateKey() {
        LocalDateTime liftedAt = LocalDateTime.of(2026, 11, 26, 12, 0);

        forwarder.onAccountPunishmentLifted(new AccountPunishmentLiftedEvent(7L, true, true, liftedAt));
        forwarder.onAccountPunishmentLifted(new AccountPunishmentLiftedEvent(7L, false, true, liftedAt));

        ArgumentCaptor<String> types = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> payloads = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter, times(2)).append(
                org.mockito.ArgumentMatchers.eq("identity"),
                org.mockito.ArgumentMatchers.eq("NOTIFICATION_EVENT"),
                types.capture(),
                org.mockito.ArgumentMatchers.eq("notif:user:7"),
                payloads.capture());
        assertThat(types.getAllValues()).containsExactly(
                NotificationEventTypes.ACCOUNT_UNBANNED, NotificationEventTypes.ACCOUNT_UNMUTED);
        assertThat(payloads.getAllValues()).allSatisfy(
                payload -> assertThat(payload).isInstanceOf(AccountPunishmentLiftedEvent.class));
    }
}
