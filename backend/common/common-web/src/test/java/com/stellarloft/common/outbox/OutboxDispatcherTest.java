package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxDispatcherTest {

    private final OutboxMapper outboxMapper = mock(OutboxMapper.class);
    private final OutboxHandler handler = mock(OutboxHandler.class);
    private final OutboxProperties properties = new OutboxProperties();
    private OutboxDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new OutboxDispatcher(outboxMapper, properties);
    }

    @Test
    void recoversStuckRowsAndDispatchesInIdOrder() throws Exception {
        OutboxMessage first = message(1L, 0);
        OutboxMessage second = message(2L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), eq(50)))
                .thenReturn(List.of(1L, 2L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.markSending(eq(2L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(first);
        when(outboxMapper.selectById(2L)).thenReturn(second);

        int delivered = dispatcher.dispatchBatch("content", handler);

        assertThat(delivered).isEqualTo(2);
        InOrder order = inOrder(outboxMapper, handler);
        order.verify(outboxMapper).recoverStuck(any(), any());
        order.verify(outboxMapper).selectClaimableIds(eq("content"), any(), eq(50));
        order.verify(outboxMapper).markSending(eq(1L), anyString(), any());
        order.verify(handler).dispatch(first);
        order.verify(outboxMapper).markSent(eq(1L), any());
        order.verify(outboxMapper).markSending(eq(2L), anyString(), any());
        order.verify(handler).dispatch(second);
        order.verify(outboxMapper).markSent(eq(2L), any());
    }

    @Test
    void skipsRowsClaimedByAnotherInstance() throws Exception {
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(0);

        int delivered = dispatcher.dispatchBatch("content", handler);

        assertThat(delivered).isZero();
        verify(handler, never()).dispatch(any());
        verify(outboxMapper, never()).markSent(any(), any());
    }

    @Test
    void retryableFailureUsesExponentialBackoff() throws Exception {
        OutboxMessage message = message(1L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(message);
        doThrow(OutboxDispatchException.retryable("temporary"))
                .when(handler).dispatch(message);

        dispatcher.dispatchBatch("content", handler);

        verify(outboxMapper).markRetry(eq(1L), eq(1), any(LocalDateTime.class), eq("temporary"), any());
        verify(outboxMapper, never()).markFailed(any(), anyString(), any());
    }

    @Test
    void retryableFailureAtMaxAttemptsBecomesFailed() throws Exception {
        OutboxMessage message = message(1L, properties.getMaxAttempts() - 1);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(message);
        doThrow(OutboxDispatchException.retryable("still down"))
                .when(handler).dispatch(message);

        dispatcher.dispatchBatch("content", handler);

        verify(outboxMapper).markFailed(eq(1L), eq("still down"), any());
        verify(outboxMapper, never()).markRetry(any(), anyInt(), any(), anyString(), any());
    }

    @Test
    void permanentAndSkippableFailuresAreTerminal() throws Exception {
        OutboxMessage permanent = message(1L, 0);
        OutboxMessage skipped = message(2L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L, 2L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.markSending(eq(2L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(permanent);
        when(outboxMapper.selectById(2L)).thenReturn(skipped);
        doThrow(OutboxDispatchException.permanent("bad payload")).when(handler).dispatch(permanent);
        doThrow(OutboxDispatchException.skip("target gone")).when(handler).dispatch(skipped);

        dispatcher.dispatchBatch("content", handler);

        verify(outboxMapper).markFailed(eq(1L), eq("bad payload"), any());
        verify(outboxMapper).markSkipped(eq(2L), eq("target gone"), any());
    }

    private static OutboxMessage message(long id, int attempts) {
        OutboxMessage message = new OutboxMessage();
        message.setId(id);
        message.setAttempts(attempts);
        message.setTopic("TOPIC");
        message.setEventType("TYPE");
        return message;
    }
}
