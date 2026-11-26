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
}
