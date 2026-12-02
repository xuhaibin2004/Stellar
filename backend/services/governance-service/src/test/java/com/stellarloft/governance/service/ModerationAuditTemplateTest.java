package com.stellarloft.governance.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModerationAuditTemplateTest {

    private final ModerationLogService moderationLogService = mock(ModerationLogService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private ModerationAuditTemplate template;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        template = new ModerationAuditTemplate(moderationLogService, transactionManager);
    }

    @Test
    void remoteSuccessMarksSuccessAndRunsAfterCommitAction() {
        when(moderationLogService.begin(1L, "HIDE", "POST", 2L, "reason")).thenReturn(10L);
        AtomicBoolean afterSuccess = new AtomicBoolean();

        String result = template.execute(1L, "HIDE", "POST", 2L, "reason",
                () -> "ok", () -> afterSuccess.set(true));

        assertThat(result).isEqualTo("ok");
        assertThat(afterSuccess).isTrue();
        verify(moderationLogService).markSuccess(10L);
        verify(transactionManager, org.mockito.Mockito.times(2)).commit(any());
    }

    @Test
    void remoteFailureMarksFailedAndRethrows() {
        when(moderationLogService.begin(1L, "HIDE", "POST", 2L, "reason")).thenReturn(10L);

        assertThatThrownBy(() -> template.execute(1L, "HIDE", "POST", 2L, "reason",
                () -> {
                    throw new IllegalStateException("remote down");
                }, null))
                .isInstanceOf(IllegalStateException.class);

        verify(moderationLogService).markFailed(10L, "remote down");
    }

    @Test
    void auditCompletionFailureKeepsPendingForReconciliation() {
        when(moderationLogService.begin(1L, "HIDE", "POST", 2L, "reason")).thenReturn(10L);
        org.mockito.Mockito.doThrow(new IllegalStateException("audit write failed"))
                .when(moderationLogService).markSuccess(10L);

        assertThatThrownBy(() -> template.execute(1L, "HIDE", "POST", 2L, "reason",
                () -> "ok", null))
                .isInstanceOf(IllegalStateException.class);

        verify(moderationLogService, org.mockito.Mockito.never()).markFailed(eq(10L), any());
    }

    @Test
    void overloadSuccessMarksSuccessWithResultDerivedDetail() {
        when(moderationLogService.begin(1L, "USER_REPUTATION_ADJUST", "USER", 2L, "pending delta=-50"))
                .thenReturn(10L);
        AtomicBoolean afterSuccess = new AtomicBoolean();

        String result = template.execute(1L, "USER_REPUTATION_ADJUST", "USER", 2L, "pending delta=-50",
                remote -> "人工调分 nominal=-50（实际 applied=" + remote + "）：刷分处罚",
                () -> "-10", () -> afterSuccess.set(true));

        assertThat(result).isEqualTo("-10");
        assertThat(afterSuccess).isTrue();
        // 终态文案由 finalDetailFn 依据远端结果生成，与 SUCCESS 同一条 UPDATE 写入
        verify(moderationLogService).markSuccess(10L, "人工调分 nominal=-50（实际 applied=-10）：刷分处罚");
        verify(transactionManager, org.mockito.Mockito.times(2)).commit(any());
    }

    @Test
    void overloadAuditCompletionFailureKeepsPendingDetailForReconciliation() {
        when(moderationLogService.begin(1L, "USER_REPUTATION_ADJUST", "USER", 2L, "pending delta=-50"))
                .thenReturn(10L);
        org.mockito.Mockito.doThrow(new IllegalStateException("audit write failed"))
                .when(moderationLogService).markSuccess(10L, "人工调分 nominal=-50（实际 applied=-10）：刷分处罚");

        assertThatThrownBy(() -> template.execute(1L, "USER_REPUTATION_ADJUST", "USER", 2L, "pending delta=-50",
                remote -> "人工调分 nominal=-50（实际 applied=" + remote + "）：刷分处罚",
                () -> "-10", null))
                .isInstanceOf(IllegalStateException.class);

        // 远端已成功但终态写入失败：不标 FAILED，PENDING 行保留 pendingDetail 待对账
        verify(moderationLogService, org.mockito.Mockito.never()).markFailed(eq(10L), any());
    }
}
