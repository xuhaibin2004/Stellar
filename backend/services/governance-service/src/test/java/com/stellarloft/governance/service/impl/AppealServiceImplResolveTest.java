package com.stellarloft.governance.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.AppealRestorer;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.domain.service.RestorationStatus;
import com.stellarloft.governance.dto.ResolveAppealRequest;
import com.stellarloft.governance.entity.Appeal;
import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.governance.map.AppealMapper;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.support.AppealRateLimiter;
import com.stellarloft.governance.vo.AdminAppealItem;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AppealServiceImpl} 审理侧单测（通过 / 驳回）。
 *
 * <p>用<b>真实</b> {@link ModerationAuditTemplate}（mock 掉 {@link ModerationLogService}）：
 * 远端失败时审计必须落 FAILED、工单必须退回 PENDING——这两点只有走真实模板才验证得到。
 *
 * <p>覆盖：USER_BAN 非 ADMIN 403、自审 403、MODERATOR 原处置人回避 / ADMIN 豁免（detail 带标记）、
 * CAS 抢占 0 行 409、5 类联动恢复、远端异常回退、通过 / 驳回各写 1 条审计 + 1 个事件、
 * {@code restoration_status} 真实落库。
 */
class AppealServiceImplResolveTest {

    private static final long APPLICANT_ID = 100L;
    private static final long OPERATOR_ID = 7L;
    private static final long TARGET_ID = 999L;
    private static final long APPEAL_ID = 1L;
    private static final long AUDIT_ID = 500L;

    private AppealMapper appealMapper;
    private UserFacade userFacade;
    private AppealRestorer appealRestorer;
    private AuditRecorder auditRecorder;
    private ApplicationEventPublisher eventPublisher;
    private ModerationLogService moderationLogService;
    private AppealServiceImpl service;
    private Appeal row;

    @BeforeEach
    void setUp() {
        appealMapper = mock(AppealMapper.class);
        userFacade = mock(UserFacade.class);
        appealRestorer = mock(AppealRestorer.class);
        auditRecorder = mock(AuditRecorder.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        moderationLogService = mock(ModerationLogService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new AppealServiceImpl(appealMapper, mock(ModerationLogMapper.class),
                mock(ModerationTargetRegistry.class), userFacade, mock(AppealRateLimiter.class),
                appealRestorer, auditRecorder, new ModerationAuditTemplate(moderationLogService, txManager),
                eventPublisher, new TransactionTemplate(txManager), new ObjectMapper());

        row = new Appeal();
        row.setId(APPEAL_ID);
        row.setApplicantId(APPLICANT_ID);
        row.setAppealType("CONTENT_HIDE");
        row.setTargetType("POST");
        row.setTargetId(TARGET_ID);
        row.setTargetTitle("标题");
        row.setStatus("PENDING");
        row.setOriginOperatorId(OPERATOR_ID);
        when(appealMapper.selectById(APPEAL_ID)).thenReturn(row);
        when(userFacade.requireActiveUser(OPERATOR_ID))
                .thenReturn(new UserBrief(OPERATOR_ID, "mod", "版主", null, "ADMIN"));
        when(userFacade.roleOf(APPLICANT_ID)).thenReturn("USER");
        when(userFacade.findBriefs(any())).thenReturn(Map.of());
        when(moderationLogService.begin(anyLong(), anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(AUDIT_ID);
        when(appealMapper.claimForProcessing(eq(APPEAL_ID), eq(OPERATOR_ID), any())).thenReturn(1);
        when(appealMapper.markApproved(eq(APPEAL_ID), eq(OPERATOR_ID), any(), anyString(), any())).thenReturn(1);
        when(appealMapper.markRejected(eq(APPEAL_ID), eq(OPERATOR_ID), any(), any())).thenReturn(1);
        when(appealRestorer.restore(eq(OPERATOR_ID), any())).thenReturn(RestorationStatus.RESTORED);
    }

    private void operatorRole(String role) {
        when(userFacade.requireActiveUser(OPERATOR_ID))
                .thenReturn(new UserBrief(OPERATOR_ID, "op", "操作人", null, role));
    }

    private ResolveAppealRequest approve() {
        return new ResolveAppealRequest("APPROVE", "同意恢复");
    }

    private ResolveAppealRequest reject() {
        return new ResolveAppealRequest("REJECT", "证据不足");
    }

    // ===== 权限 =====

    @Test
    void banAppealRequiresAdmin() {
        operatorRole("MODERATOR");
        row.setAppealType("USER_BAN");
        row.setTargetType("USER");
        row.setTargetId(APPLICANT_ID);

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verify(appealMapper, never()).claimForProcessing(anyLong(), anyLong(), any());
    }

    @Test
    void cannotResolveOwnAppeal() {
        when(appealMapper.selectById(APPEAL_ID)).thenAnswer(invocation -> {
            row.setApplicantId(OPERATOR_ID);
            return row;
        });

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void moderatorCannotResolveAppealHeHandledOriginally() {
        operatorRole("MODERATOR");

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void moderatorCannotResolveAppealFromAnotherModerator() {
        operatorRole("MODERATOR");
        row.setOriginOperatorId(123L);
        when(userFacade.roleOf(APPLICANT_ID)).thenReturn("MODERATOR");

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    /** R13 裁定：单 ADMIN 站点允许 ADMIN 豁免原处置人回避，但审计 detail 必须留痕 */
    @Test
    void adminIsExemptFromOriginOperatorRuleWithAuditMarker() {
        operatorRole("ADMIN");

        AdminAppealItem item = service.resolve(OPERATOR_ID, APPEAL_ID, approve());

        assertThat(item.id()).isEqualTo(APPEAL_ID);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(moderationLogService).markSuccess(eq(AUDIT_ID), detail.capture());
        assertThat(detail.getValue()).contains("[原处置人复核]");
        assertThat(detail.getValue()).contains("申诉通过");
    }

    // ===== CAS 抢占失败 =====

    @Test
    void claimConflictReturnsStateNotAllowed() {
        operatorRole("ADMIN");
        when(appealMapper.claimForProcessing(eq(APPEAL_ID), eq(OPERATOR_ID), any())).thenReturn(0);

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(appealMapper, never()).markApproved(anyLong(), anyLong(), any(), anyString(), any());
    }

    // ===== 五类联动恢复 =====

    @Test
    void contentHideApprovePersistsRestoredStatus() {
        operatorRole("ADMIN");

        service.resolve(OPERATOR_ID, APPEAL_ID, approve());

        verify(appealRestorer).restore(eq(OPERATOR_ID), any());
        verify(appealMapper).markApproved(eq(APPEAL_ID), eq(OPERATOR_ID), any(),
                eq(RestorationStatus.RESTORED), any());
    }

    @Test
    void alreadyRestoredStatusIsPersisted() {
        operatorRole("ADMIN");
        when(appealRestorer.restore(eq(OPERATOR_ID), any())).thenReturn(RestorationStatus.ALREADY_RESTORED);

        service.resolve(OPERATOR_ID, APPEAL_ID, approve());

        verify(appealMapper).markApproved(eq(APPEAL_ID), eq(OPERATOR_ID), any(),
                eq(RestorationStatus.ALREADY_RESTORED), any());
    }

    @Test
    void contentDeleteApproveMarksManualRequired() {
        operatorRole("ADMIN");
        row.setAppealType("CONTENT_DELETE");
        when(appealRestorer.restore(eq(OPERATOR_ID), any())).thenReturn(RestorationStatus.MANUAL_REQUIRED);

        service.resolve(OPERATOR_ID, APPEAL_ID, approve());

        verify(appealMapper).markApproved(eq(APPEAL_ID), eq(OPERATOR_ID), any(),
                eq(RestorationStatus.MANUAL_REQUIRED), any());
    }

    @Test
    void userBanApproveUnbansThroughRestorer() {
        operatorRole("ADMIN");
        row.setAppealType("USER_BAN");
        row.setTargetType("USER");
        row.setTargetId(APPLICANT_ID);
        when(appealRestorer.restore(eq(OPERATOR_ID), any())).thenReturn(RestorationStatus.RESTORED);

        service.resolve(OPERATOR_ID, APPEAL_ID, approve());

        verify(appealRestorer).restore(eq(OPERATOR_ID), any());
        verify(appealMapper).markApproved(eq(APPEAL_ID), eq(OPERATOR_ID), any(),
                eq(RestorationStatus.RESTORED), any());
    }

    // ===== 远端失败回退 =====

    @Test
    void remoteStateConflictAfterClaimRollsBackToPending() {
        operatorRole("ADMIN");
        // 典型场景：板块已停用 / 父问题非 PUBLISHED —— 抢占已成功，但远端业务拒绝
        when(appealRestorer.restore(eq(OPERATOR_ID), any()))
                .thenThrow(new BizException(ErrorCode.STATE_NOT_ALLOWED, "板块已停用，无法发布"));

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        // 关键：抢占成功后必须回退 PENDING，否则工单滞留 PROCESSING，只能等 5 分钟僵尸回收
        verify(appealMapper).rollbackToPending(eq(APPEAL_ID), any());
        verify(appealMapper, never()).markApproved(anyLong(), anyLong(), any(), anyString(), any());
    }

    @Test
    void remoteFailureMarksAuditFailedRollsBackAndThrows500() {
        operatorRole("ADMIN");
        when(appealRestorer.restore(eq(OPERATOR_ID), any()))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "内容服务不可用"));

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR));

        // 审计留 FAILED 痕迹
        verify(moderationLogService).markFailed(eq(AUDIT_ID), anyString());
        // 工单退回 PENDING（pending_guard 保持 1）
        verify(appealMapper).rollbackToPending(eq(APPEAL_ID), any());
        verify(appealMapper, never()).markApproved(anyLong(), anyLong(), any(), anyString(), any());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    // ===== 驳回：单步 CAS + 审计 + 事件 =====

    @Test
    void rejectWritesAuditAndEvent() {
        operatorRole("ADMIN");
        row.setOriginOperatorId(null);

        service.resolve(OPERATOR_ID, APPEAL_ID, reject());

        verify(appealMapper).markRejected(eq(APPEAL_ID), eq(OPERATOR_ID), eq("证据不足"), any());
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).record(eq(OPERATOR_ID), eq(ModerationAction.APPEAL_REJECT),
                eq(ModerationTargetType.APPEAL), eq(APPEAL_ID), detail.capture());
        assertThat(detail.getValue()).contains("申诉驳回");
        assertThat(detail.getValue()).doesNotContain("[原处置人复核]");

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        AppealResolvedEvent published = (AppealResolvedEvent) event.getValue();
        assertThat(published.approved()).isFalse();
        assertThat(published.restorationStatus()).isEqualTo(RestorationStatus.NONE);
        assertThat(published.appealId()).isEqualTo(APPEAL_ID);
        assertThat(published.recipientId()).isEqualTo(APPLICANT_ID);
    }

    @Test
    void rejectRequiresHandleNote() {
        operatorRole("ADMIN");

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, new ResolveAppealRequest("REJECT", "  ")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(appealMapper, never()).markRejected(anyLong(), anyLong(), any(), any());
    }

    @Test
    void rejectOnAlreadyHandledAppealIsConflict() {
        operatorRole("ADMIN");
        when(appealMapper.markRejected(eq(APPEAL_ID), eq(OPERATOR_ID), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, reject()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    // ===== 通过：审计 + 事件 + 终态 =====

    @Test
    void approveWritesAuditSuccessAndEventWithRestoration() {
        operatorRole("ADMIN");

        service.resolve(OPERATOR_ID, APPEAL_ID, approve());

        // PENDING 审计先落，成功后按最终文案标 SUCCESS
        verify(moderationLogService).begin(eq(OPERATOR_ID), eq(ModerationAction.APPEAL_APPROVE),
                eq(ModerationTargetType.APPEAL), eq(APPEAL_ID), anyString());
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(moderationLogService).markSuccess(eq(AUDIT_ID), detail.capture());
        assertThat(detail.getValue()).contains("申诉通过").contains("恢复=RESTORED");

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        AppealResolvedEvent published = (AppealResolvedEvent) event.getValue();
        assertThat(published.approved()).isTrue();
        assertThat(published.restorationStatus()).isEqualTo(RestorationStatus.RESTORED);
        assertThat(published.appealType()).isEqualTo("CONTENT_HIDE");
        assertThat(published.targetId()).isEqualTo(TARGET_ID);
        // 申诉闭环只写 APPEAL_APPROVE（不额外写 USER_UNBAN / POST_UNHIDE）
        verify(auditRecorder, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    void invalidDecisionIsRejected() {
        operatorRole("ADMIN");

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, new ResolveAppealRequest("MAYBE", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void missingAppealIsNotFound() {
        when(appealMapper.selectById(APPEAL_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void inactiveOperatorIsForbidden() {
        when(userFacade.requireActiveUser(OPERATOR_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND));

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void plainUserIsForbidden() {
        operatorRole("USER");

        assertThatThrownBy(() -> service.resolve(OPERATOR_ID, APPEAL_ID, approve()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void resolvedItemCarriesTimestampsFromReloadedRow() {
        operatorRole("ADMIN");
        when(appealMapper.selectById(APPEAL_ID)).thenAnswer(invocation -> {
            row.setStatus("APPROVED");
            row.setHandledBy(OPERATOR_ID);
            row.setHandledAt(LocalDateTime.of(2026, 3, 1, 12, 30));
            row.setRestorationStatus(RestorationStatus.RESTORED);
            return row;
        });

        AdminAppealItem item = service.resolve(OPERATOR_ID, APPEAL_ID, approve());

        assertThat(item.status()).isEqualTo("APPROVED");
        assertThat(item.restorationStatus()).isEqualTo(RestorationStatus.RESTORED);
    }
}
