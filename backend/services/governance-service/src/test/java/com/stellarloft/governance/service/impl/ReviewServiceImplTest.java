package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单条审核（approve / reject）回归测试。
 *
 * <p>核心不变量：
 * <ol>
 *   <li>操作者权限一律以 identity 实时查库为准，<b>完全不信任 JWT role</b>；</li>
 *   <li>操作者不存在 → 403（不泄漏 20004）、被封禁/停用 → ACCOUNT_DISABLED 原样上抛；</li>
 *   <li>版主只能审核 USER 作者；管理员不受作者角色限制；</li>
 *   <li>作者已注销（roleOf 抛 20004）→ 放行，避免待审队列断链；</li>
 *   <li>roleOf 的其他异常（下游故障）→ fail-closed 上抛，绝不放行。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
class ReviewServiceImplTest {

    private static final Long OPERATOR_ID = 100L;
    private static final Long AUTHOR_ID = 300L;
    private static final Long TARGET_ID = 1L;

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
        lenient().when(registry.of(anyString())).thenReturn(handler);
        lenient().when(handler.adminRef(TARGET_ID)).thenReturn(ref(AUTHOR_ID));
        lenient().when(handler.approve(TARGET_ID)).thenReturn(ref(AUTHOR_ID));
        lenient().when(handler.reject(eq(TARGET_ID), anyString())).thenReturn(ref(AUTHOR_ID));
        lenient().when(auditTemplate.execute(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Object result = ((Supplier<?>) invocation.getArgument(5)).get();
                    Runnable afterSuccess = invocation.getArgument(6);
                    if (afterSuccess != null) {
                        afterSuccess.run();
                    }
                    return result;
                });
    }

    private static AdminTargetRef ref(Long authorId) {
        return new AdminTargetRef(TARGET_ID, authorId, "待审标题", "PENDING", false, false, false, null);
    }

    private static UserBrief operator(String role) {
        return new UserBrief(OPERATOR_ID, "operator", "审核员", null, role);
    }

    private void givenOperator(String role) {
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(operator(role));
    }

    // ===== 正常路径 =====

    @Test
    void adminApprovesUserContentWithoutQueryingAuthorRole() {
        givenOperator(UserRole.ADMIN);

        reviewService.approve("POST", TARGET_ID, OPERATOR_ID, "看起来没问题");

        verify(handler).approve(TARGET_ID);
        verify(auditTemplate).execute(eq(OPERATOR_ID), anyString(), eq("POST"), eq(TARGET_ID),
                eq("看起来没问题"), any(), any());
        // 管理员不受作者角色限制，也不该为省一次查询而放弃实时校验操作者本身
        verify(userService, never()).roleOf(anyLong());
    }

    @Test
    void moderatorApprovesUserAuthoredContent() {
        givenOperator(UserRole.MODERATOR);
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.USER);

        reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null);

        verify(handler).approve(TARGET_ID);
        verify(userService).roleOf(AUTHOR_ID);
    }

    @Test
    void moderatorRejectsWithRequiredNote() {
        givenOperator(UserRole.MODERATOR);
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.USER);

        reviewService.reject("POST", TARGET_ID, OPERATOR_ID, "  内容不合规  ");

        // 备注必须 trim 后再写回 review_note
        verify(handler).reject(TARGET_ID, "内容不合规");
        verify(auditTemplate).execute(eq(OPERATOR_ID), anyString(), eq("POST"), eq(TARGET_ID),
                eq("内容不合规"), any(), any());
    }

    // ===== 操作者实时校验（P0-4 核心）=====

    /**
     * JWT 里仍是 MODERATOR、库里已被降级为 USER：不得再审核。
     * 旧实现直接信任 controller 传入的 operatorRole，这条会漏放。
     */
    @Test
    void demotedOperatorIsForbiddenEvenThoughJwtSaysModerator() {
        givenOperator(UserRole.USER);

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        verify(handler, never()).approve(anyLong());
        verifyNoInteractions(auditTemplate);
    }

    @Test
    void disabledOperatorPropagatesAccountDisabled() {
        when(userService.requireActiveUser(OPERATOR_ID))
                .thenThrow(new BizException(ErrorCode.ACCOUNT_DISABLED));

        assertThatThrownBy(() -> reviewService.reject("POST", TARGET_ID, OPERATOR_ID, "驳回"))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.ACCOUNT_DISABLED));

        verify(handler, never()).reject(anyLong(), anyString());
        verifyNoInteractions(auditTemplate);
    }

    @Test
    void missingOperatorIsReportedAsForbiddenNotNotFound() {
        when(userService.requireActiveUser(OPERATOR_ID))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND));

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void nullOperatorIsForbidden() {
        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, null, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        verifyNoInteractions(auditTemplate);
    }

    // ===== 作者角色约束 =====

    @Test
    void moderatorCannotReviewAdminAuthoredContent() {
        givenOperator(UserRole.MODERATOR);
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.ADMIN);

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        verify(handler, never()).approve(anyLong());
    }

    @Test
    void moderatorCannotReviewModeratorAuthoredContent() {
        givenOperator(UserRole.MODERATOR);
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.MODERATOR);

        assertThatThrownBy(() -> reviewService.reject("POST", TARGET_ID, OPERATOR_ID, "驳回"))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void selfReviewIsValidationFailure() {
        givenOperator(UserRole.MODERATOR);
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(OPERATOR_ID));

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        // 自审在查作者角色之前就短路，不发多余的下游调用
        verify(userService, never()).roleOf(anyLong());
        verifyNoInteractions(auditTemplate);
    }

    // ===== 已注销作者豁免（P0-4）=====

    /** 待审期间作者注销：identity 抛 20004，版主单条审核必须放行，否则队列断链 */
    @Test
    void moderatorMayApproveWhenAuthorWasDeregistered() {
        givenOperator(UserRole.MODERATOR);
        when(userService.roleOf(AUTHOR_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND));

        reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null);

        verify(handler).approve(TARGET_ID);
    }

    @Test
    void moderatorMayRejectWhenAuthorWasDeregistered() {
        givenOperator(UserRole.MODERATOR);
        when(userService.roleOf(AUTHOR_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND));

        reviewService.reject("POST", TARGET_ID, OPERATOR_ID, "内容不合规");

        verify(handler).reject(TARGET_ID, "内容不合规");
    }

    /** roleOf 的其他异常（identity 不可用等）必须 fail-closed，绝不能被当成「作者已注销」放行 */
    @Test
    void nonNotFoundAuthorLookupFailureIsFailClosed() {
        givenOperator(UserRole.MODERATOR);
        when(userService.roleOf(AUTHOR_ID))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "identity down"));

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR));

        verify(handler, never()).approve(anyLong());
        verifyNoInteractions(auditTemplate);
    }

    // ===== 参数与目标校验 =====

    @Test
    void rejectWithoutNoteIsValidationFailure() {
        assertThatThrownBy(() -> reviewService.reject("POST", TARGET_ID, OPERATOR_ID, "   "))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(auditTemplate);
    }

    @Test
    void unknownTargetTypeIsValidationFailure() {
        assertThatThrownBy(() -> reviewService.approve("COMMENT", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void missingTargetIsNotFound() {
        givenOperator(UserRole.MODERATOR);
        // 契约：adminRef 对已删除目标抛 20004（不会返回 null）
        when(handler.adminRef(TARGET_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "目标不存在"));

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(auditTemplate);
    }

    /** 远端异常返回 null 时按「目标不存在」处理，绝不能空指针或越权放行 */
    @Test
    void nullAdminRefIsTreatedAsNotFound() {
        givenOperator(UserRole.MODERATOR);
        when(handler.adminRef(TARGET_ID)).thenReturn(null);

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    /** 目标作者为 NULL（历史脏数据 / 已硬删）同样按不存在处理，不能让版主越权通过 */
    @Test
    void targetWithoutAuthorIsTreatedAsNotFound() {
        givenOperator(UserRole.MODERATOR);
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(null));

        assertThatThrownBy(() -> reviewService.approve("POST", TARGET_ID, OPERATOR_ID, null))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }
}
