package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.BatchItemOutcome;
import com.stellarloft.governance.dto.BatchModerationRequest;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.TargetKey;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.ReportService;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 批量内容处置回归测试：能力矩阵 fail-fast 整单拒绝、预检与执行分离、
 * 类型组 + ID 升序执行、单项失败隔离、HIDE/DELETE 成功后联动收敛。
 */
@ExtendWith(MockitoExtension.class)
class ModerationServiceImplBatchTest {

    private static final Long OPERATOR_ID = 100L;
    private static final Long AUTHOR_A = 300L;
    private static final Long AUTHOR_B = 301L;
    private static final Long ADMIN_AUTHOR = 302L;
    private static final String REASON = "批量处置原因";

    @Mock
    private ModerationTargetRegistry registry;
    @Mock
    private UserFacade userService;
    @Mock
    private ModerationAuditTemplate auditTemplate;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private ObjectProvider<ReportService> reportServiceProvider;
    @Mock
    private ReportService reportService;
    @Mock
    private ModerationTargetHandler postHandler;
    @Mock
    private ModerationTargetHandler questionHandler;
    @Mock
    private ModerationTargetHandler answerHandler;
    @Mock
    private ModerationTargetHandler commentHandler;

    private ModerationServiceImpl moderationService;

    @BeforeEach
    void setUp() {
        moderationService = new ModerationServiceImpl(registry, userService, auditTemplate, eventPublisher,
                reportServiceProvider);
        lenient().when(auditTemplate.execute(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(5)).get());
        lenient().when(reportServiceProvider.getObject()).thenReturn(reportService);
        lenient().when(registry.of(anyString()))
                .thenAnswer(invocation -> handlerOf(invocation.getArgument(0, String.class)));
    }

    private ModerationTargetHandler handlerOf(String type) {
        return switch (type) {
            case ReportTargetType.POST -> postHandler;
            case ReportTargetType.QUESTION -> questionHandler;
            case ReportTargetType.ANSWER -> answerHandler;
            case ReportTargetType.COMMENT -> commentHandler;
            default -> mock(ModerationTargetHandler.class);
        };
    }

    private static AdminTargetRef ref(Long id, Long authorId) {
        return new AdminTargetRef(id, authorId, "标题" + id, "PUBLISHED", false, false, false, null);
    }

    private static UserBrief brief(Long id, String role) {
        return new UserBrief(id, "user" + id, "nick" + id, null, role);
    }

    private void givenModerator() {
        lenient().when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
    }

    private static BatchItemOutcome outcomeOf(BatchOperationResponse response, String type, Long id) {
        return response.items().stream()
                .filter(item -> item.targetType().equals(type) && item.targetId().equals(id))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void unknownActionRejectedWithoutAnyExecution() {
        BatchModerationRequest request = new BatchModerationRequest("FROBNICATE",
                List.of(new TargetKey(ReportTargetType.POST, 1L)), REASON, null);

        BizException error = assertThrows(BizException.class,
                () -> moderationService.batchModerate(OPERATOR_ID, request));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        verifyNoInteractions(registry, userService, auditTemplate, eventPublisher, reportService);
    }

    @Test
    void messageTargetTypeRejected() {
        BatchModerationRequest request = new BatchModerationRequest("DELETE",
                List.of(new TargetKey(ReportTargetType.MESSAGE, 1L)), REASON, null);

        BizException error = assertThrows(BizException.class,
                () -> moderationService.batchModerate(OPERATOR_ID, request));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.getMessage()).contains("批量处置仅支持");
        verifyNoInteractions(auditTemplate, userService, eventPublisher, reportService);
    }

    @Test
    void capabilityMatrixFailsFast() {
        BatchModerationRequest request = new BatchModerationRequest("PIN",
                List.of(new TargetKey(ReportTargetType.ANSWER, 1L), new TargetKey(ReportTargetType.POST, 2L)),
                REASON, null);

        BizException error = assertThrows(BizException.class,
                () -> moderationService.batchModerate(OPERATOR_ID, request));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.getMessage()).isEqualTo("目标类型 ANSWER 不支持 PIN 动作");
        verifyNoInteractions(auditTemplate, userService, eventPublisher, reportService);
    }

    @Test
    void commentHideRejected() {
        BatchModerationRequest request = new BatchModerationRequest("HIDE",
                List.of(new TargetKey(ReportTargetType.COMMENT, 1L)), REASON, null);

        BizException error = assertThrows(BizException.class,
                () -> moderationService.batchModerate(OPERATOR_ID, request));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.getMessage()).isEqualTo("目标类型 COMMENT 不支持 HIDE 动作");
        verifyNoInteractions(auditTemplate, userService, eventPublisher, reportService);
    }

    @Test
    void batchExecutesInTypeGroupAndAscendingIdOrder() {
        givenModerator();
        // 请求顺序刻意打乱（POST:3、POST:2、QUESTION:5、QUESTION:9 越权项）
        BatchModerationRequest request = new BatchModerationRequest("HIDE",
                List.of(new TargetKey(ReportTargetType.QUESTION, 5L),
                        new TargetKey(ReportTargetType.POST, 3L),
                        new TargetKey(ReportTargetType.QUESTION, 9L),
                        new TargetKey(ReportTargetType.POST, 2L)),
                REASON, null);
        lenient().when(postHandler.adminRefs(anyCollection())).thenReturn(Map.of(
                2L, ref(2L, AUTHOR_A), 3L, ref(3L, AUTHOR_A)));
        lenient().when(questionHandler.adminRefs(anyCollection())).thenReturn(Map.of(
                5L, ref(5L, AUTHOR_B), 9L, ref(9L, ADMIN_AUTHOR)));
        lenient().when(postHandler.applyFlag(anyLong(), any(), anyBoolean())).thenReturn(ref(2L, AUTHOR_A));
        lenient().when(questionHandler.applyFlag(anyLong(), any(), anyBoolean())).thenReturn(ref(5L, AUTHOR_B));
        lenient().when(userService.rolesOf(anyCollection()))
                .thenReturn(Map.of(AUTHOR_A, UserRole.USER, AUTHOR_B, UserRole.USER, ADMIN_AUTHOR, UserRole.ADMIN));

        BatchOperationResponse response = moderationService.batchModerate(OPERATOR_ID, request);

        assertThat(response.total()).isEqualTo(4);
        assertThat(response.succeeded()).isEqualTo(3);
        assertThat(response.failed()).isEqualTo(1);
        assertThat(outcomeOf(response, ReportTargetType.QUESTION, 9L).outcome())
                .isEqualTo(BatchItemOutcome.OUTCOME_FAILED);
        assertThat(outcomeOf(response, ReportTargetType.QUESTION, 9L).errorCode()).isEqualTo(10004);

        InOrder inOrder = inOrder(auditTemplate);
        inOrder.verify(auditTemplate).execute(eq(OPERATOR_ID), eq("POST_HIDE"), eq(ReportTargetType.POST),
                eq(2L), eq(REASON), any(), any());
        inOrder.verify(auditTemplate).execute(eq(OPERATOR_ID), eq("POST_HIDE"), eq(ReportTargetType.POST),
                eq(3L), eq(REASON), any(), any());
        inOrder.verify(auditTemplate).execute(eq(OPERATOR_ID), eq("QUESTION_HIDE"), eq(ReportTargetType.QUESTION),
                eq(5L), eq(REASON), any(), any());
        // O(1) 批量预检：每类型恰 1 次 adminRefs，全批恰 1 次 rolesOf，禁止单查
        verify(postHandler, times(1)).adminRefs(anyCollection());
        verify(questionHandler, times(1)).adminRefs(anyCollection());
        verify(userService, times(1)).rolesOf(anyCollection());
        verify(userService, never()).roleOf(anyLong());
        verify(userService, never()).findBriefs(any());
    }

    @Test
    void moderatorOverAdminAuthorMarkedFailedButOthersExecute() {
        givenModerator();
        BatchModerationRequest request = new BatchModerationRequest("HIDE",
                List.of(new TargetKey(ReportTargetType.POST, 2L), new TargetKey(ReportTargetType.POST, 3L)),
                REASON, null);
        lenient().when(postHandler.adminRefs(anyCollection())).thenReturn(Map.of(
                2L, ref(2L, AUTHOR_A), 3L, ref(3L, ADMIN_AUTHOR)));
        lenient().when(postHandler.applyFlag(eq(2L), any(), anyBoolean())).thenReturn(ref(2L, AUTHOR_A));
        lenient().when(userService.rolesOf(anyCollection()))
                .thenReturn(Map.of(AUTHOR_A, UserRole.USER, ADMIN_AUTHOR, UserRole.ADMIN));

        BatchOperationResponse response = moderationService.batchModerate(OPERATOR_ID, request);

        assertThat(outcomeOf(response, ReportTargetType.POST, 3L).success()).isFalse();
        assertThat(outcomeOf(response, ReportTargetType.POST, 3L).errorCode()).isEqualTo(10004);
        assertThat(outcomeOf(response, ReportTargetType.POST, 2L).outcome())
                .isEqualTo(BatchItemOutcome.OUTCOME_RESOLVED);
        assertThat(response.succeeded()).isEqualTo(1);
        assertThat(response.failed()).isEqualTo(1);
        verify(auditTemplate, times(1)).execute(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void singleItemConflictDoesNotAbortBatch() {
        lenient().when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.ADMIN));
        BatchModerationRequest request = new BatchModerationRequest("HIDE",
                List.of(new TargetKey(ReportTargetType.POST, 2L), new TargetKey(ReportTargetType.POST, 3L)),
                REASON, null);
        lenient().when(postHandler.adminRefs(anyCollection())).thenReturn(Map.of(
                2L, ref(2L, AUTHOR_A), 3L, ref(3L, AUTHOR_B)));
        lenient().when(userService.rolesOf(anyCollection()))
                .thenReturn(Map.of(AUTHOR_A, UserRole.USER, AUTHOR_B, UserRole.USER));
        lenient().when(postHandler.applyFlag(eq(2L), any(), anyBoolean()))
                .thenThrow(new BizException(ErrorCode.STATE_NOT_ALLOWED, "已被抢先处理"));
        lenient().when(postHandler.applyFlag(eq(3L), any(), anyBoolean())).thenReturn(ref(3L, AUTHOR_B));

        BatchOperationResponse response = moderationService.batchModerate(OPERATOR_ID, request);

        BatchItemOutcome conflict = outcomeOf(response, ReportTargetType.POST, 2L);
        assertThat(conflict.success()).isFalse();
        assertThat(conflict.outcome()).isEqualTo(BatchItemOutcome.OUTCOME_FAILED);
        assertThat(conflict.errorCode()).isEqualTo(20005);
        assertThat(outcomeOf(response, ReportTargetType.POST, 3L).outcome())
                .isEqualTo(BatchItemOutcome.OUTCOME_RESOLVED);
        assertThat(response.succeeded()).isEqualTo(1);
        assertThat(response.failed()).isEqualTo(1);
        verify(auditTemplate, times(2)).execute(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void convergePendingReportsFalseSkipsConvergence() {
        lenient().when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.ADMIN));
        BatchModerationRequest request = new BatchModerationRequest("HIDE",
                List.of(new TargetKey(ReportTargetType.POST, 2L)), REASON, false);
        lenient().when(postHandler.adminRefs(anyCollection())).thenReturn(Map.of(2L, ref(2L, AUTHOR_A)));
        lenient().when(postHandler.applyFlag(anyLong(), any(), anyBoolean())).thenReturn(ref(2L, AUTHOR_A));
        lenient().when(userService.rolesOf(anyCollection())).thenReturn(Map.of(AUTHOR_A, UserRole.USER));

        BatchOperationResponse response = moderationService.batchModerate(OPERATOR_ID, request);

        assertThat(response.succeeded()).isEqualTo(1);
        verify(reportService, never()).convergeByTargetModeration(any(), any(), any(), any());
    }

    @Test
    void hideBatchConvergesEachHiddenTarget() {
        lenient().when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.ADMIN));
        BatchModerationRequest request = new BatchModerationRequest("HIDE",
                List.of(new TargetKey(ReportTargetType.POST, 2L), new TargetKey(ReportTargetType.POST, 3L)),
                REASON, null);
        lenient().when(postHandler.adminRefs(anyCollection())).thenReturn(Map.of(
                2L, ref(2L, AUTHOR_A), 3L, ref(3L, AUTHOR_B)));
        lenient().when(postHandler.applyFlag(anyLong(), any(), anyBoolean()))
                .thenAnswer(invocation -> ref(invocation.getArgument(0, Long.class), AUTHOR_A));
        lenient().when(userService.rolesOf(anyCollection()))
                .thenReturn(Map.of(AUTHOR_A, UserRole.USER, AUTHOR_B, UserRole.USER));

        BatchOperationResponse response = moderationService.batchModerate(OPERATOR_ID, request);

        assertThat(response.succeeded()).isEqualTo(2);
        verify(reportService, times(1)).convergeByTargetModeration(OPERATOR_ID, ReportTargetType.POST, 2L, REASON);
        verify(reportService, times(1)).convergeByTargetModeration(OPERATOR_ID, ReportTargetType.POST, 3L, REASON);
    }
}
