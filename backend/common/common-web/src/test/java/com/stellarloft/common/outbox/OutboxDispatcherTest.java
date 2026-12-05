package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.Mockito.times;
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
        when(outboxMapper.markSent(any(), anyString(), any())).thenReturn(1);

        int delivered = dispatcher.dispatchBatch("content", handler);

        assertThat(delivered).isEqualTo(2);
        InOrder order = inOrder(outboxMapper, handler);
        order.verify(outboxMapper).recoverStuck(eq("content"), any(), any());
        order.verify(outboxMapper).selectClaimableIds(eq("content"), any(), eq(50));
        order.verify(outboxMapper).markSending(eq(1L), anyString(), any());
        order.verify(handler).dispatch(first);
        order.verify(outboxMapper).markSent(eq(1L), anyString(), any());
        order.verify(outboxMapper).markSending(eq(2L), anyString(), any());
        order.verify(handler).dispatch(second);
        order.verify(outboxMapper).markSent(eq(2L), anyString(), any());
    }

    @Test
    void skipsRowsClaimedByAnotherInstance() throws Exception {
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(0);

        int delivered = dispatcher.dispatchBatch("content", handler);

        assertThat(delivered).isZero();
        verify(handler, never()).dispatch(any());
        verify(outboxMapper, never()).markSent(any(), anyString(), any());
    }

    /** 每次回写都必须带上 markSending 生成的 claimId，否则围栏失效 */
    @Test
    void writeBackCarriesTheSameClaimIdAsMarkSending() throws Exception {
        OutboxMessage message = message(1L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(message);
        when(outboxMapper.markSent(any(), anyString(), any())).thenReturn(1);

        dispatcher.dispatchBatch("content", handler);

        ArgumentCaptor<String> claimId = ArgumentCaptor.forClass(String.class);
        verify(outboxMapper).markSending(eq(1L), claimId.capture(), any());
        verify(outboxMapper).markSent(eq(1L), eq(claimId.getValue()), any());
    }

    /**
     * 慢投递期间行被 recoverStuck 回收并由实例 B 认领：markSent 返回 0，
     * 不得计入 delivered，也不得抛异常影响同批其它行。
     */
    @Test
    void lostLeaseOnSentIsNotCountedAsDelivered() throws Exception {
        OutboxMessage message = message(1L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(message);
        when(outboxMapper.markSent(eq(1L), anyString(), any())).thenReturn(0);

        int delivered = dispatcher.dispatchBatch("content", handler);

        assertThat(delivered).isZero();
        verify(handler).dispatch(message);
    }

    @Test
    void lostLeaseOnRetryIsNotReportedAsScheduled() throws Exception {
        OutboxMessage message = message(1L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(message);
        when(outboxMapper.markRetry(any(), anyString(), anyInt(), any(), anyString(), any())).thenReturn(0);
        doThrow(OutboxDispatchException.retryable("temporary")).when(handler).dispatch(message);

        int delivered = dispatcher.dispatchBatch("content", handler);

        assertThat(delivered).isZero();
        verify(outboxMapper).markRetry(eq(1L), anyString(), eq(1), any(LocalDateTime.class),
                eq("temporary"), any());
        verify(outboxMapper, never()).markSent(any(), anyString(), any());
    }

    @Test
    void lostLeaseOnTerminalFailuresIsNotReportedAsResolved() throws Exception {
        OutboxMessage permanent = message(1L, 0);
        OutboxMessage skipped = message(2L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L, 2L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.markSending(eq(2L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(permanent);
        when(outboxMapper.selectById(2L)).thenReturn(skipped);
        when(outboxMapper.markFailed(any(), anyString(), anyString(), any())).thenReturn(0);
        when(outboxMapper.markSkipped(any(), anyString(), anyString(), any())).thenReturn(0);
        doThrow(OutboxDispatchException.permanent("bad payload")).when(handler).dispatch(permanent);
        doThrow(OutboxDispatchException.skip("target gone")).when(handler).dispatch(skipped);

        assertThat(dispatcher.dispatchBatch("content", handler)).isZero();

        verify(outboxMapper).markFailed(eq(1L), anyString(), eq("bad payload"), any());
        verify(outboxMapper).markSkipped(eq(2L), anyString(), eq("target gone"), any());
    }

    @Test
    void retryableFailureUsesExponentialBackoff() throws Exception {
        OutboxMessage message = message(1L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(message);
        when(outboxMapper.markRetry(any(), anyString(), anyInt(), any(), anyString(), any())).thenReturn(1);
        doThrow(OutboxDispatchException.retryable("temporary"))
                .when(handler).dispatch(message);

        dispatcher.dispatchBatch("content", handler);

        verify(outboxMapper).markRetry(eq(1L), anyString(), eq(1), any(LocalDateTime.class),
                eq("temporary"), any());
        verify(outboxMapper, never()).markFailed(any(), anyString(), anyString(), any());
    }

    @Test
    void retryableFailureAtMaxAttemptsBecomesFailed() throws Exception {
        OutboxMessage message = message(1L, properties.getMaxAttempts() - 1);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt())).thenReturn(List.of(1L));
        when(outboxMapper.markSending(eq(1L), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(message);
        when(outboxMapper.markFailed(any(), anyString(), anyString(), any())).thenReturn(1);
        doThrow(OutboxDispatchException.retryable("still down"))
                .when(handler).dispatch(message);

        dispatcher.dispatchBatch("content", handler);

        verify(outboxMapper).markFailed(eq(1L), anyString(), eq("still down"), any());
        verify(outboxMapper, never()).markRetry(any(), anyString(), anyInt(), any(), anyString(), any());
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
        when(outboxMapper.markFailed(any(), anyString(), anyString(), any())).thenReturn(1);
        when(outboxMapper.markSkipped(any(), anyString(), anyString(), any())).thenReturn(1);
        doThrow(OutboxDispatchException.permanent("bad payload")).when(handler).dispatch(permanent);
        doThrow(OutboxDispatchException.skip("target gone")).when(handler).dispatch(skipped);

        dispatcher.dispatchBatch("content", handler);

        verify(outboxMapper).markFailed(eq(1L), anyString(), eq("bad payload"), any());
        verify(outboxMapper).markSkipped(eq(2L), anyString(), eq("target gone"), any());
    }

    @Test
    void claimIdIsPropagatedToFailureWriteBacks() throws Exception {
        OutboxMessage retried = message(1L, 0);
        OutboxMessage failed = message(2L, 0);
        OutboxMessage skipped = message(3L, 0);
        when(outboxMapper.selectClaimableIds(eq("content"), any(), anyInt()))
                .thenReturn(List.of(1L, 2L, 3L));
        when(outboxMapper.markSending(any(), anyString(), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(retried);
        when(outboxMapper.selectById(2L)).thenReturn(failed);
        when(outboxMapper.selectById(3L)).thenReturn(skipped);
        when(outboxMapper.markRetry(any(), anyString(), anyInt(), any(), anyString(), any())).thenReturn(1);
        when(outboxMapper.markFailed(any(), anyString(), anyString(), any())).thenReturn(1);
        when(outboxMapper.markSkipped(any(), anyString(), anyString(), any())).thenReturn(1);
        doThrow(OutboxDispatchException.retryable("retry me")).when(handler).dispatch(retried);
        doThrow(OutboxDispatchException.permanent("never")).when(handler).dispatch(failed);
        doThrow(OutboxDispatchException.skip("gone")).when(handler).dispatch(skipped);

        dispatcher.dispatchBatch("content", handler);

        ArgumentCaptor<String> sendingClaim = ArgumentCaptor.forClass(String.class);
        verify(outboxMapper, times(3)).markSending(any(), sendingClaim.capture(), any());
        ArgumentCaptor<String> retryClaim = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> failedClaim = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> skippedClaim = ArgumentCaptor.forClass(String.class);
        verify(outboxMapper).markRetry(any(), retryClaim.capture(), anyInt(), any(), anyString(), any());
        verify(outboxMapper).markFailed(any(), failedClaim.capture(), anyString(), any());
        verify(outboxMapper).markSkipped(any(), skippedClaim.capture(), anyString(), any());

        assertThat(retryClaim.getValue()).isEqualTo(sendingClaim.getAllValues().get(0));
        assertThat(failedClaim.getValue()).isEqualTo(sendingClaim.getAllValues().get(1));
        assertThat(skippedClaim.getValue()).isEqualTo(sendingClaim.getAllValues().get(2));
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
