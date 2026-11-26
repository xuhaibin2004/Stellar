package com.stellarloft.governance.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.ReportCreateRequest;
import com.stellarloft.governance.dto.ResolveReportRequest;
import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.governance.map.ReportMapper;
import com.stellarloft.governance.service.impl.ReportServiceImpl;
import com.stellarloft.governance.support.ReportRateLimiter;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        transactionTemplate = new TransactionTemplate(txManager);
        service = new ReportServiceImpl(reportMapper, registry, userFacade, rateLimiter,
                auditRecorder, eventPublisher, transactionTemplate);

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
                auditRecorder, eventPublisher, new TransactionTemplate(spyTxManager));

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
