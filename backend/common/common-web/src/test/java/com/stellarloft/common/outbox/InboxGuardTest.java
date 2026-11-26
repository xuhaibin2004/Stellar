package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InboxGuardTest {

    private final OutboxMapper outboxMapper = mock(OutboxMapper.class);
    private final InboxGuard guard = new InboxGuard(outboxMapper);

    @Test
    void duplicateEventSkipsAction() {
        when(outboxMapper.insertIgnoreInbox(eq("notification"), eq("event-1"), any())).thenReturn(0);
        AtomicBoolean invoked = new AtomicBoolean();

        guard.execute("notification", "event-1", () -> invoked.set(true));

        assertThat(invoked).isFalse();
    }

    @Test
    void firstDeliveryRunsActionAndReturnsValue() {
        when(outboxMapper.insertIgnoreInbox(eq("identity"), eq("event-1"), any())).thenReturn(1);

        String result = guard.execute("identity", "event-1", () -> "ok");

        assertThat(result).isEqualTo("ok");
    }

    @Test
    void actionFailurePropagatesSoTransactionRollsBackInboxRow() {
        when(outboxMapper.insertIgnoreInbox(eq("identity"), eq("event-1"), any())).thenReturn(1);

        assertThatThrownBy(() -> guard.execute("identity", "event-1", () -> {
            throw new IllegalStateException("business failed");
        })).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingEventIdKeepsLegacyNonIdempotentBehavior() {
        AtomicBoolean invoked = new AtomicBoolean();

        guard.execute("identity", null, () -> invoked.set(true));

        assertThat(invoked).isTrue();
        verify(outboxMapper, never()).insertIgnoreInbox(any(), any(), any());
    }
}
