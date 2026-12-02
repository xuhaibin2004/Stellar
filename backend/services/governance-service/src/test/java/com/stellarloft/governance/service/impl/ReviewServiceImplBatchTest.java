package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.BatchItemOutcome;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchReviewRequest;
import com.stellarloft.governance.dto.TargetKey;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 批量审核回归测试：决策/备注整单校验、O(1) 批量预检（禁止单查 adminRef/roleOf/findBriefs）、
 * 自审与越权逐项 FAILED、目标缺失不执行、已注销作者放行、去重与单项失败隔离。
 *
 * <p>P0-4 追加：操作者权限一律以 identity 实时查库结果为准（不再信任 JWT role），
 * 且整单只做一次 O(1) 验活。
 */
@ExtendWith(MockitoExtension.class)
class ReviewServiceImplBatchTest {

    private static final Long OPERATOR_ID = 100L;
    private static final Long AUTHOR_A = 300L;
    private static final Long AUTHOR_B = 301L;
    private static final Long ADMIN_AUTHOR = 302L;

    @Mock
    private ModerationTargetRegistry registry;
    @Mock
    private UserFacade userService;
    @Mock
    private ModerationAuditTemplate auditTemplate;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private ModerationTargetHandler handler;

    private ReviewServiceImpl reviewService;

    @BeforeEach
    void setUp() {
        reviewService = new ReviewServiceImpl(registry, userService, auditTemplate, eventPublisher);
        // 直通 stub：执行远端动作 Supplier，并在成功后触发 AFTER_COMMIT 通知回调（镜像真实状态机次序）
        lenient().when(auditTemplate.execute(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Object result = ((Supplier<?>) invocation.getArgument(5)).get();
                    Runnable afterSuccess = invocation.getArgument(6);
                    if (afterSuccess != null) {
                        afterSuccess.run();
                    }
                    return result;
                });
        lenient().when(registry.of(anyString())).thenReturn(handler);
    }

    private static AdminTargetRef ref(Long id, Long authorId) {
        return new AdminTargetRef(id, authorId, "标题" + id, "PENDING", false, false, false, null);
    }

    private static TargetKey post(long id) {
        return new TargetKey(ReportTargetType.POST, id);
    }

    private static BatchReviewRequest approveRequest(List<TargetKey> items) {
        return new BatchReviewRequest("APPROVE", items, null);
    }

    private static UserBrief operator(String role) {
        return new UserBrief(OPERATOR_ID, "operator", "审核员", null, role);
    }

    /** 实时验活返回指定角色的操作者（缺省 MODERATOR，与历史用例一致） */
    private void givenOperatorRole(String role) {
        lenient().when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(operator(role));
    }

    /** stub 批量 adminRefs 与批量 rolesOf（缺省返回空 Map = 作者全部视为已注销放行，用例按需覆盖） */
    private void givenRefsAndRoles(Map<Long, Long> authors, Map<Long, String> roles) {
        givenOperatorRole(UserRole.MODERATOR);
        Map<Long, AdminTargetRef> refs = new HashMap<>();
        authors.forEach((id, authorId) -> refs.put(id, ref(id, authorId)));
        lenient().when(handler.adminRefs(anyCollection())).thenReturn(refs);
        lenient().when(userService.rolesOf(anyCollection())).thenReturn(roles);
        lenient().when(handler.approve(anyLong())).thenAnswer(invocation -> ref(invocation.getArgument(0, Long.class), null));
    }

    private static BatchItemOutcome outcomeOf(BatchOperationResponse response, Long id) {
        return response.items().stream()
                .filter(item -> item.targetId().equals(id))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void invalidDecisionRejected() {
        BatchReviewRequest request = new BatchReviewRequest("DELETE", List.of(post(1L)), null);

        BizException error = assertThrows(BizException.class,
                () -> reviewService.batchReview(OPERATOR_ID, request));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.getMessage()).isEqualTo("decision 仅支持 APPROVE / REJECT");
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    @Test
    void rejectWithoutNoteRejected() {
        BatchReviewRequest request = new BatchReviewRequest("REJECT", List.of(post(1L)), "   ");

        BizException error = assertThrows(BizException.class,
                () -> reviewService.batchReview(OPERATOR_ID, request));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.getMessage()).isEqualTo("请填写驳回原因");
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    @Test
    void unknownTargetTypeRejected() {
        BatchReviewRequest request = new BatchReviewRequest("APPROVE",
                List.of(post(1L), new TargetKey(ReportTargetType.COMMENT, 2L)), null);

        BizException error = assertThrows(BizException.class,
                () -> reviewService.batchReview(OPERATOR_ID, request));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.getMessage()).isEqualTo("批量审核仅支持 POST / QUESTION / ANSWER");
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    /** P0-4：整单只做一次实时验活（O(1)），不在循环里逐条查操作者 */
    @Test
    void batchChecksOperatorExactlyOnce() {
        givenRefsAndRoles(Map.of(1L, AUTHOR_A, 2L, AUTHOR_B),
                Map.of(AUTHOR_A, UserRole.USER, AUTHOR_B, UserRole.USER));

        reviewService.batchReview(OPERATOR_ID, approveRequest(List.of(post(1L), post(2L))));

        verify(userService, times(1)).requireActiveUser(OPERATOR_ID);
    }

    /** P0-4：JWT 里仍是 MODERATOR、库里已被降级为 USER 的旧版主 → 整单 403，不写审计/通知 */
    @Test
    void degradedOperatorIsRejectedForWholeBatch() {
        givenOperatorRole(UserRole.USER);

        BizException error = assertThrows(BizException.class,
                () -> reviewService.batchReview(OPERATOR_ID, approveRequest(List.of(post(1L)))));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(error.getMessage()).isEqualTo("无权限执行审核操作");
        verify(handler, never()).adminRefs(anyCollection());
        verify(handler, never()).approve(anyLong());
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    /** P0-4：被封禁 / 停用的操作者 → ACCOUNT_DISABLED 原样上抛（fail-closed） */
    @Test
    void disabledOperatorIsRejectedForWholeBatch() {
        when(userService.requireActiveUser(OPERATOR_ID))
                .thenThrow(new BizException(ErrorCode.ACCOUNT_DISABLED));

        BizException error = assertThrows(BizException.class,
                () -> reviewService.batchReview(OPERATOR_ID, approveRequest(List.of(post(1L)))));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_DISABLED);
        verify(handler, never()).adminRefs(anyCollection());
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    /** P0-4：操作者已注销（identity 20004）→ 统一转 403，不泄漏「用户不存在」 */
    @Test
    void deletedOperatorIsRejectedAsForbidden() {
        when(userService.requireActiveUser(OPERATOR_ID))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND));

        BizException error = assertThrows(BizException.class,
                () -> reviewService.batchReview(OPERATOR_ID, approveRequest(List.of(post(1L)))));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    @Test
    void batchPreCheckMarksSelfReviewAndPrivilegedAuthorsAsFailed() {
        // 2 正常 + 1 自审（作者=操作者）+ 1 ADMIN 作者（操作者 MODERATOR）
        givenRefsAndRoles(
                Map.of(1L, AUTHOR_A, 2L, AUTHOR_B, 3L, OPERATOR_ID, 4L, ADMIN_AUTHOR),
                Map.of(AUTHOR_A, UserRole.USER, AUTHOR_B, UserRole.USER, ADMIN_AUTHOR, UserRole.ADMIN));
        BatchReviewRequest request = approveRequest(List.of(post(1L), post(2L), post(3L), post(4L)));

        BatchOperationResponse response = reviewService.batchReview(OPERATOR_ID, request);

        assertThat(response.total()).isEqualTo(4);
        assertThat(response.succeeded()).isEqualTo(2);
        assertThat(response.converged()).isEqualTo(0);
        assertThat(response.failed()).isEqualTo(2);
        assertThat(outcomeOf(response, 1L).outcome()).isEqualTo(BatchItemOutcome.OUTCOME_RESOLVED);
        assertThat(outcomeOf(response, 2L).outcome()).isEqualTo(BatchItemOutcome.OUTCOME_RESOLVED);
        assertThat(outcomeOf(response, 3L).success()).isFalse();
        assertThat(outcomeOf(response, 3L).errorCode()).isEqualTo(10001);
        assertThat(outcomeOf(response, 4L).errorCode()).isEqualTo(10004);
        verify(handler, times(2)).approve(anyLong());
        verify(handler, never()).reject(anyLong(), anyString());
    }

    /** 管理员不受作者角色限制：实时角色是 ADMIN 时批量审核 ADMIN 作者内容也放行 */
    @Test
    void adminOperatorMayReviewPrivilegedAuthors() {
        givenOperatorRole(UserRole.ADMIN);
        Map<Long, AdminTargetRef> refs = Map.of(1L, ref(1L, ADMIN_AUTHOR));
        lenient().when(handler.adminRefs(anyCollection())).thenReturn(refs);
        lenient().when(userService.rolesOf(anyCollection())).thenReturn(Map.of(ADMIN_AUTHOR, UserRole.ADMIN));
        lenient().when(handler.approve(anyLong())).thenAnswer(invocation -> ref(1L, null));

        BatchOperationResponse response = reviewService.batchReview(OPERATOR_ID, approveRequest(List.of(post(1L))));

        assertThat(response.succeeded()).isEqualTo(1);
        verify(handler).approve(1L);
    }

    @Test
    void adminRefsCalledOncePerTypeAndNeverSingleAdminRef() {
        givenRefsAndRoles(Map.of(1L, AUTHOR_A, 2L, AUTHOR_B),
                Map.of(AUTHOR_A, UserRole.USER, AUTHOR_B, UserRole.USER));
        BatchReviewRequest request = approveRequest(List.of(post(1L), post(2L)));

        reviewService.batchReview(OPERATOR_ID, request);

        verify(handler, times(1)).adminRefs(anyCollection());
        verify(handler, never()).adminRef(anyLong());
        verify(userService, times(1)).rolesOf(anyCollection());
        verify(userService, never()).roleOf(anyLong());
        verify(userService, never()).findBriefs(any());
    }

    @Test
    void missingTargetMarkedFailedWithoutExecution() {
        // adminRefs 只回 1L：远端把 2L 判为不存在（20004 跳过语义）
        givenRefsAndRoles(Map.of(1L, AUTHOR_A), Map.of(AUTHOR_A, UserRole.USER));
        BatchReviewRequest request = approveRequest(List.of(post(1L), post(2L)));

        BatchOperationResponse response = reviewService.batchReview(OPERATOR_ID, request);

        BatchItemOutcome missing = outcomeOf(response, 2L);
        assertThat(missing.success()).isFalse();
        assertThat(missing.outcome()).isEqualTo(BatchItemOutcome.OUTCOME_FAILED);
        assertThat(missing.errorCode()).isEqualTo(20004);
        verify(handler, times(1)).approve(1L);
        verify(handler, never()).approve(eq(2L));
    }

    @Test
    void deregisteredAuthorIsAllowedForModerator() {
        // rolesOf 缺作者键 = 作者已注销 → 放行（镜像单条 roleOf 20004 豁免）
        givenRefsAndRoles(Map.of(1L, AUTHOR_A), Map.of());
        BatchReviewRequest request = approveRequest(List.of(post(1L)));

        BatchOperationResponse response = reviewService.batchReview(OPERATOR_ID, request);

        assertThat(outcomeOf(response, 1L).outcome()).isEqualTo(BatchItemOutcome.OUTCOME_RESOLVED);
        assertThat(response.failed()).isEqualTo(0);
    }

    @Test
    void duplicateItemsDeduplicated() {
        givenRefsAndRoles(Map.of(1L, AUTHOR_A), Map.of(AUTHOR_A, UserRole.USER));
        BatchReviewRequest request = approveRequest(List.of(post(1L), post(1L)));

        BatchOperationResponse response = reviewService.batchReview(OPERATOR_ID, request);

        assertThat(response.total()).isEqualTo(1);
        assertThat(response.succeeded()).isEqualTo(1);
        verify(handler, times(1)).approve(anyLong());
    }

    @Test
    void remoteStateConflictIsolatedPerItem() {
        givenRefsAndRoles(Map.of(1L, AUTHOR_A, 2L, AUTHOR_B),
                Map.of(AUTHOR_A, UserRole.USER, AUTHOR_B, UserRole.USER));
        lenient().when(handler.approve(eq(1L)))
                .thenThrow(new BizException(ErrorCode.STATE_NOT_ALLOWED, "已被抢先审核"));
        BatchReviewRequest request = approveRequest(List.of(post(1L), post(2L)));

        BatchOperationResponse response = reviewService.batchReview(OPERATOR_ID, request);

        BatchItemOutcome conflict = outcomeOf(response, 1L);
        assertThat(conflict.success()).isFalse();
        assertThat(conflict.outcome()).isEqualTo(BatchItemOutcome.OUTCOME_FAILED);
        assertThat(conflict.errorCode()).isEqualTo(20005);
        assertThat(outcomeOf(response, 2L).outcome()).isEqualTo(BatchItemOutcome.OUTCOME_RESOLVED);
        assertThat(response.succeeded()).isEqualTo(1);
        assertThat(response.failed()).isEqualTo(1);
    }
}
