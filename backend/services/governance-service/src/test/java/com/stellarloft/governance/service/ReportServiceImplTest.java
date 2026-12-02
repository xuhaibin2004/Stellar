package com.stellarloft.governance.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.BatchItemOutcome;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchResolveReportRequest;
import com.stellarloft.governance.dto.ReportCreateRequest;
import com.stellarloft.governance.dto.ResolveReportRequest;
import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.governance.map.ReportMapper;
import com.stellarloft.governance.service.impl.ReportServiceImpl;
import com.stellarloft.governance.support.ReportRateLimiter;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportServiceImplTest {

    private ReportMapper reportMapper;
    private ModerationTargetRegistry registry;
    private ModerationTargetHandler targetHandler;
    private UserFacade userFacade;
    private ReportRateLimiter rateLimiter;
    private AuditRecorder auditRecorder;
    private ApplicationEventPublisher eventPublisher;
    private TransactionTemplate transactionTemplate;
    private ModerationService moderationService;
    private ReportServiceImpl service;

    @BeforeEach
    void setUp() {
        reportMapper = mock(ReportMapper.class);
        registry = mock(ModerationTargetRegistry.class);
        targetHandler = mock(ModerationTargetHandler.class);
        userFacade = mock(UserFacade.class);
        rateLimiter = mock(ReportRateLimiter.class);
        auditRecorder = mock(AuditRecorder.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        moderationService = mock(ModerationService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        transactionTemplate = new TransactionTemplate(txManager);
        service = new ReportServiceImpl(reportMapper, registry, userFacade, rateLimiter,
                auditRecorder, eventPublisher, transactionTemplate, moderationService);

        when(registry.of(ReportTargetType.POST)).thenReturn(targetHandler);
        when(targetHandler.snapshot(200L, 10L))
                .thenReturn(new ModerationTargetHandler.TargetSnapshot(99L, "bad post", null));
    }

    @Test
    void translatesConcurrentUniqueKeyViolationToDuplicateReport409() {
        when(reportMapper.selectCount(any())).thenReturn(0L);
        doThrow(new DuplicateKeyException("uk_pending_report"))
                .when(reportMapper).insert(any(Report.class));

        ReportCreateRequest req = new ReportCreateRequest(ReportTargetType.POST, 200L, "SPAM", "duplicate rush");

        assertThatThrownBy(() -> service.create(10L, req))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_REPORT));
        verify(rateLimiter).tryAcquire(10L);
    }

    @Test
    void executesRemoteChecksBeforeOpeningWriteTransaction() {
        when(reportMapper.selectCount(any())).thenReturn(0L);
        doThrow(new DuplicateKeyException("uk_pending_report"))
                .when(reportMapper).insert(any(Report.class));

        PlatformTransactionManager spyTxManager = mock(PlatformTransactionManager.class);
        TransactionStatus txStatus = new SimpleTransactionStatus();
        when(spyTxManager.getTransaction(any(TransactionDefinition.class))).thenReturn(txStatus);
        ReportServiceImpl orderedService = new ReportServiceImpl(reportMapper, registry, userFacade, rateLimiter,
                auditRecorder, eventPublisher, new TransactionTemplate(spyTxManager), moderationService);

        assertThatThrownBy(() -> orderedService.create(
                10L, new ReportCreateRequest(ReportTargetType.POST, 200L, "SPAM", null)))
                .isInstanceOf(BizException.class);

        InOrder order = inOrder(userFacade, targetHandler, spyTxManager);
        order.verify(userFacade).requireActiveUser(10L);
        order.verify(targetHandler).snapshot(200L, 10L);
        order.verify(spyTxManager).getTransaction(any(TransactionDefinition.class));
    }

    @Test
    void resolveIsConditionalAndOnlyWinnerWritesAudit() {
        Report report = pendingReport(99L);
        when(reportMapper.selectById(500L)).thenReturn(report);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "mod", "Mod", null, "MODERATOR"));
        when(userFacade.roleOf(99L)).thenReturn("USER");
        when(reportMapper.update(any(), any())).thenReturn(1);
        when(userFacade.findBriefs(any())).thenReturn(Map.of(
                10L, new UserBrief(10L, "mod", "Mod", null, "MODERATOR"),
                99L, new UserBrief(99L, "author", "Author", null, "USER")));

        service.resolve(10L, 500L, new ResolveReportRequest("REJECTED", "ok"));

        verify(auditRecorder).record(any(), any(), any(), any(), any());
        verify(eventPublisher).publishEvent(any(ReportResolvedEvent.class));
    }

    @Test
    void concurrentResolveLoserGetsStateErrorWithoutAuditOrNotification() {
        Report report = pendingReport(99L);
        when(reportMapper.selectById(500L)).thenReturn(report);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "mod", "Mod", null, "MODERATOR"));
        when(userFacade.roleOf(99L)).thenReturn("USER");
        when(reportMapper.update(any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.resolve(10L, 500L, new ResolveReportRequest("REJECTED", null)))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(auditRecorder, never()).record(any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publishEvent(any(ReportResolvedEvent.class));
    }

    @Test
    void moderatorCannotResolveReportAgainstSelfOrAnotherPrivilegedUser() {
        Report selfReport = pendingReport(10L);
        when(reportMapper.selectById(500L)).thenReturn(selfReport);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "mod", "Mod", null, "MODERATOR"));

        assertThatThrownBy(() -> service.resolve(10L, 500L, new ResolveReportRequest("REJECTED", null)))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
        verify(reportMapper, never()).update(any(), any());

        Report adminReport = pendingReport(99L);
        when(reportMapper.selectById(501L)).thenReturn(adminReport);
        when(userFacade.roleOf(99L)).thenReturn("ADMIN");
        assertThatThrownBy(() -> service.resolve(10L, 501L, new ResolveReportRequest("REJECTED", null)))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
        verify(reportMapper, never()).update(any(), any());
    }

    @Test
    void reporterCannotResolveOwnReportEvenWhenTargetAuthorIsGone() {
        // targetAuthorId == null 的举报（作者已注销）曾走提前 return，绕过了自批拦截
        Report report = pendingReport(null);
        when(reportMapper.selectById(500L)).thenReturn(report);
        when(userFacade.requireActiveUser(7L))
                .thenReturn(new UserBrief(7L, "mod", "Mod", null, "MODERATOR"));

        assertThatThrownBy(() -> service.resolve(7L, 500L, new ResolveReportRequest("REJECTED", null)))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
        verify(reportMapper, never()).update(any(), any());

        BatchOperationResponse response = service.batchResolve(7L,
                new BatchResolveReportRequest(List.of(500L), "REJECTED", null, true));
        assertThat(response.succeeded()).isZero();
        assertThat(response.failed()).isEqualTo(1);
        assertThat(response.items().get(0).success()).isFalse();
        verify(reportMapper, never()).update(any(), any());
    }

    // ===== 治理运营轮次新增：targetAction 目标处置 + 同目标收敛 + 批量处理 =====

    @Test
    void targetActionDispatchedBeforeTransaction() {
        Report report = pendingReport(99L);
        when(reportMapper.selectById(500L)).thenReturn(report);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "mod", "Mod", null, "MODERATOR"));
        when(userFacade.roleOf(99L)).thenReturn("USER");
        when(reportMapper.update(any(), any())).thenReturn(1);
        when(userFacade.findBriefs(any())).thenReturn(Map.of());

        service.resolve(10L, 500L, new ResolveReportRequest("ACCEPTED", "删帖处理", null, "DELETE"));

        verify(moderationService).applyTargetAction(10L, "POST", 200L, "DELETE", "删帖处理");
        // 目标处置先于短事务内的主工单条件更新
        InOrder order = inOrder(moderationService, reportMapper);
        order.verify(moderationService).applyTargetAction(10L, "POST", 200L, "DELETE", "删帖处理");
        order.verify(reportMapper).update(any(), any());
    }

    @Test
    void targetGoneStillResolvesWithAnnotation() {
        Report report = pendingReport(99L);
        when(reportMapper.selectById(500L)).thenReturn(report);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "admin", "Admin", null, "ADMIN"));
        when(reportMapper.update(any(), any())).thenReturn(1);
        when(userFacade.findBriefs(any())).thenReturn(Map.of());
        doThrow(new BizException(ErrorCode.NOT_FOUND, "目标不存在"))
                .when(moderationService).applyTargetAction(any(), any(), any(), any(), any());

        service.resolve(10L, 500L, new ResolveReportRequest("ACCEPTED", null, null, "DELETE"));

        // 目标已被他人清理（20004）：受理收敛照常完成，审计注明
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).record(eq(10L), eq(ModerationAction.REPORT_RESOLVE), eq("REPORT"),
                eq(500L), detail.capture());
        assertThat(detail.getValue()).contains("目标已不存在/已被清理");
        verify(eventPublisher).publishEvent(any(ReportResolvedEvent.class));
    }

    @Test
    void targetActionFailureAbortsResolve() {
        Report report = pendingReport(99L);
        when(reportMapper.selectById(500L)).thenReturn(report);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "admin", "Admin", null, "ADMIN"));
        doThrow(new BizException(ErrorCode.STATE_NOT_ALLOWED, "目标不可处置"))
                .when(moderationService).applyTargetAction(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> service.resolve(10L, 500L, new ResolveReportRequest("ACCEPTED", null, null, "HIDE")))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        // 处置失败中断：待审举报保持 PENDING，零审计零通知
        verify(reportMapper, never()).update(any(), any());
        verify(auditRecorder, never()).record(any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publishEvent(any(ReportResolvedEvent.class));
    }

    @Test
    void targetActionOnlyAllowedWhenAccepted() {
        assertThatThrownBy(() -> service.resolve(10L, 500L, new ResolveReportRequest("REJECTED", null, null, "HIDE")))
                .isInstanceOf(BizException.class)
                .hasMessage("仅受理（ACCEPTED）时支持目标处置动作")
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(reportMapper, never()).update(any(), any());
    }

    @Test
    void convergeSameTargetFalseSkipsConvergenceLock() {
        Report report = pendingReport(99L);
        when(reportMapper.selectById(500L)).thenReturn(report);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "mod", "Mod", null, "MODERATOR"));
        when(userFacade.roleOf(99L)).thenReturn("USER");
        when(reportMapper.update(any(), any())).thenReturn(1);
        when(userFacade.findBriefs(any())).thenReturn(Map.of());

        service.resolve(10L, 500L, new ResolveReportRequest("ACCEPTED", "ok", false, null));

        verify(reportMapper, never()).lockPendingByTarget(any(), any(), any(), anyInt());
        verify(auditRecorder).record(eq(10L), eq(ModerationAction.REPORT_RESOLVE), eq("REPORT"),
                eq(500L), eq("ok"));
        // 无收敛行：不写 REPORT_AUTO_CONVERGE 审计
        verify(auditRecorder, never()).record(any(), eq(ModerationAction.REPORT_AUTO_CONVERGE),
                any(), any(), any());
    }

    @Test
    void batchResolveMarksConvergedSuccessorsWithoutError() {
        Report report11 = pendingReport(99L);
        report11.setId(11L);
        Report report12 = pendingReport(99L);
        report12.setId(12L);
        Report report13 = pendingReport(99L);
        report13.setId(13L);
        when(reportMapper.selectById(11L)).thenReturn(report11);
        when(reportMapper.selectById(12L)).thenReturn(report12);
        when(reportMapper.selectById(13L)).thenReturn(report13);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "admin", "Admin", null, "ADMIN"));
        when(reportMapper.update(any(), any())).thenReturn(1);
        when(reportMapper.lockPendingByTarget(eq("POST"), eq(200L), eq(11L), anyInt()))
                .thenReturn(List.of(report12, report13));

        BatchOperationResponse response = service.batchResolve(10L,
                new BatchResolveReportRequest(List.of(11L, 12L, 13L), "ACCEPTED", "整批受理", true));

        assertThat(response.total()).isEqualTo(3);
        assertThat(response.succeeded()).isEqualTo(1);
        assertThat(response.converged()).isEqualTo(2);
        assertThat(response.failed()).isZero();

        BatchItemOutcome first = response.items().get(0);
        assertThat(first.targetId()).isEqualTo(11L);
        assertThat(first.success()).isTrue();
        assertThat(first.outcome()).isEqualTo(BatchItemOutcome.OUTCOME_RESOLVED);
        BatchItemOutcome second = response.items().get(1);
        assertThat(second.targetId()).isEqualTo(12L);
        assertThat(second.success()).isTrue();
        assertThat(second.outcome()).isEqualTo(BatchItemOutcome.OUTCOME_CONVERGED);
        assertThat(second.convergedByReportId()).isEqualTo(11L);
        BatchItemOutcome third = response.items().get(2);
        assertThat(third.targetId()).isEqualTo(13L);
        assertThat(third.outcome()).isEqualTo(BatchItemOutcome.OUTCOME_CONVERGED);
        assertThat(third.convergedByReportId()).isEqualTo(11L);

        // 事件共 3 条且 reportId 各异（主工单 + 两条收敛工单）
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(3)).publishEvent(events.capture());
        assertThat(events.getAllValues().stream()
                .map(ReportResolvedEvent.class::cast)
                .map(ReportResolvedEvent::reportId))
                .containsExactly(11L, 12L, 13L);
    }

    @Test
    void batchResolveConflictWhenConcurrentlyHandled() {
        Report handled = pendingReport(99L);
        handled.setStatus("ACCEPTED");
        when(reportMapper.selectById(500L)).thenReturn(handled);

        BatchOperationResponse response = service.batchResolve(10L,
                new BatchResolveReportRequest(List.of(500L), "ACCEPTED", null, true));

        assertThat(response.total()).isEqualTo(1);
        assertThat(response.succeeded()).isZero();
        assertThat(response.failed()).isEqualTo(1);
        BatchItemOutcome outcome = response.items().get(0);
        assertThat(outcome.success()).isFalse();
        assertThat(outcome.outcome()).isEqualTo(BatchItemOutcome.OUTCOME_CONFLICT);
        assertThat(outcome.errorCode()).isEqualTo(20005);
        assertThat(outcome.message()).isEqualTo("该举报已处理");
    }

    @Test
    void convergeByTargetModerationWritesAuditAndEvents() {
        Report row12 = pendingReport(99L);
        row12.setId(12L);
        Report row13 = pendingReport(99L);
        row13.setId(13L);
        when(reportMapper.lockPendingByTarget(eq("POST"), eq(999L), eq(0L), anyInt()))
                .thenReturn(List.of(row12, row13));

        int converged = service.convergeByTargetModeration(1L, "POST", 999L, "涉黄清理");

        assertThat(converged).isEqualTo(2);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).record(eq(1L), eq(ModerationAction.REPORT_AUTO_CONVERGE), eq("POST"),
                eq(999L), detail.capture());
        assertThat(detail.getValue()).contains("count=2");

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(2)).publishEvent(events.capture());
        assertThat(events.getAllValues().stream()
                .map(ReportResolvedEvent.class::cast)
                .map(ReportResolvedEvent::reportId))
                .containsExactly(12L, 13L);
        assertThat(events.getAllValues().stream()
                .map(ReportResolvedEvent.class::cast)
                .allMatch(ReportResolvedEvent::accepted))
                .isTrue();
    }

    private static Report pendingReport(Long targetAuthorId) {
        Report report = new Report();
        report.setId(500L);
        report.setReporterId(7L);
        report.setTargetType(ReportTargetType.POST);
        report.setTargetId(200L);
        report.setTargetAuthorId(targetAuthorId);
        report.setTargetTitle("bad post");
        report.setReason("SPAM");
        report.setStatus("PENDING");
        return report;
    }
}
