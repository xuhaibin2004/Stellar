package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.ReportService;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 内容处置授权回归测试：授权必须实时查询 identity，且只在 identity 明确返回 20004 时
 * 才把作者视为已注销；任何远端故障都不能放行。
 */
@ExtendWith(MockitoExtension.class)
class ModerationServiceImplTest {

    private static final Long OPERATOR_ID = 100L;
    private static final Long POST_ID = 200L;
    private static final Long COMMENT_ID = 400L;
    private static final Long AUTHOR_ID = 300L;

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
    private ModerationTargetHandler handler;

    private ModerationServiceImpl moderationService;

    @BeforeEach
    void setUp() {
        moderationService = new ModerationServiceImpl(registry, userService, auditTemplate, eventPublisher,
                reportServiceProvider);
        lenient().when(auditTemplate.execute(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> ((java.util.function.Supplier<?>) invocation.getArgument(5)).get());
        lenient().when(handler.applyFlag(anyLong(), any(), anyBoolean())).thenReturn(
                new AdminTargetRef(POST_ID, AUTHOR_ID, "title", "PUBLISHED", false, false, false, null));
        lenient().when(reportServiceProvider.getObject()).thenReturn(reportService);
    }

    private void givenPostAuthor(Long authorId) {
        when(registry.of(ReportTargetType.POST)).thenReturn(handler);
        when(handler.adminRef(POST_ID)).thenReturn(new AdminTargetRef(
                POST_ID, authorId, "title", "PUBLISHED", false, false, false, null));
    }

    private void givenCommentAuthor(Long authorId) {
        when(registry.of(ReportTargetType.COMMENT)).thenReturn(handler);
        when(handler.adminRef(COMMENT_ID)).thenReturn(new AdminTargetRef(
                COMMENT_ID, authorId, "title", "PUBLISHED", false, false, false, null));
    }

    private static UserBrief brief(Long id, String role) {
        return new UserBrief(id, "user" + id, "nick" + id, null, role);
    }

    @Test
    void rejectsModeratorWhenAuthorLookupFails() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用"));

        BizException error = assertThrows(BizException.class,
                () -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        verify(handler, never()).applyFlag(anyLong(), any(), anyBoolean());
        verifyNoInteractions(auditTemplate, eventPublisher);
        verify(userService, never()).findBriefs(any());
    }

    @Test
    void rejectsModeratorActingOnAdminContent() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.ADMIN);

        BizException error = assertThrows(BizException.class,
                () -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(error.getMessage()).isEqualTo("版主只能处置普通用户的内容");
        verify(handler, never()).applyFlag(anyLong(), any(), anyBoolean());
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    @Test
    void rejectsModeratorActingOnModeratorContent() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.MODERATOR);

        BizException error = assertThrows(BizException.class,
                () -> moderationService.deletePost(OPERATOR_ID, POST_ID, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verify(handler, never()).delete(anyLong());
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    @Test
    void allowsModeratorActingOnUserContent() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.USER);

        assertThatCode(() -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"))
                .doesNotThrowAnyException();

        verify(handler).applyFlag(POST_ID, ModerationTargetHandler.Flag.HIDE, true);
        verify(auditTemplate).execute(eq(OPERATOR_ID), eq(ModerationAction.POST_HIDE),
                eq(ReportTargetType.POST), eq(POST_ID), eq("reason"), any(), any());
    }

    @Test
    void allowsOrphanCleanupOnlyWhenAuthorIsExplicitlyMissing() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "用户不存在"));

        assertThatCode(() -> moderationService.deletePost(OPERATOR_ID, POST_ID, "reason"))
                .doesNotThrowAnyException();

        verify(handler).delete(POST_ID);
        verify(auditTemplate).execute(eq(OPERATOR_ID), eq(ModerationAction.POST_DELETE),
                eq(ReportTargetType.POST), eq(POST_ID), eq("reason"), any(), any());
    }

    @Test
    void rejectsBannedOperator() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID))
                .thenThrow(new BizException(ErrorCode.ACCOUNT_DISABLED));

        BizException error = assertThrows(BizException.class,
                () -> moderationService.deletePost(OPERATOR_ID, POST_ID, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_DISABLED);
        verify(handler, never()).delete(anyLong());
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    @Test
    void rejectsDeletedOperatorAsForbidden() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND, "用户不存在"));

        BizException error = assertThrows(BizException.class,
                () -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verify(handler, never()).applyFlag(anyLong(), any(), anyBoolean());
        verifyNoInteractions(auditTemplate, eventPublisher);
    }

    @Test
    void usesFreshOperatorRoleInsteadOfJwtOrCache() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.USER));

        BizException error = assertThrows(BizException.class,
                () -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verify(userService, never()).roleOf(anyLong());
        verify(userService, never()).findBriefs(any());
        verify(handler, never()).applyFlag(anyLong(), any(), anyBoolean());
    }

    @Test
    void adminCanModerateWithoutAuthorLookup() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.ADMIN));

        assertThatCode(() -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"))
                .doesNotThrowAnyException();

        verify(handler).applyFlag(POST_ID, ModerationTargetHandler.Flag.HIDE, true);
        verify(userService, never()).roleOf(anyLong());
    }

    @Test
    void allowsNullAuthorAfterOperatorCheck() {
        givenPostAuthor(null);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));

        assertThatCode(() -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"))
                .doesNotThrowAnyException();

        verify(handler).applyFlag(POST_ID, ModerationTargetHandler.Flag.HIDE, true);
        verify(userService, never()).roleOf(anyLong());
    }

    @Test
    void moderatorCannotModerateOwnContent() {
        givenPostAuthor(OPERATOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));

        BizException error = assertThrows(BizException.class,
                () -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verify(userService, never()).roleOf(anyLong());
        verify(handler, never()).applyFlag(anyLong(), any(), anyBoolean());
    }

    @Test
    void rejectsNullOperatorWithoutRemoteCall() {
        givenPostAuthor(AUTHOR_ID);

        BizException error = assertThrows(BizException.class,
                () -> moderationService.hidePost(null, POST_ID, true, "reason"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verifyNoInteractions(userService, auditTemplate, eventPublisher);
        verify(handler, never()).applyFlag(anyLong(), any(), anyBoolean());
    }

    @Test
    void hidePostConvergesPendingReportsOnce() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.USER);

        moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason");

        verify(reportService, times(1)).convergeByTargetModeration(OPERATOR_ID, ReportTargetType.POST,
                POST_ID, "reason");
    }

    @Test
    void unhidePinLockNeverConverge() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.USER);

        moderationService.hidePost(OPERATOR_ID, POST_ID, false, "reason");
        moderationService.pinPost(OPERATOR_ID, POST_ID, true, "reason");
        moderationService.lockPost(OPERATOR_ID, POST_ID, true, "reason");

        verify(reportService, never()).convergeByTargetModeration(any(), any(), any(), any());
    }

    @Test
    void deleteCommentConvergesCommentType() {
        givenCommentAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.USER);

        moderationService.deleteComment(OPERATOR_ID, COMMENT_ID, "reason");

        verify(reportService, times(1)).convergeByTargetModeration(OPERATOR_ID, ReportTargetType.COMMENT,
                COMMENT_ID, "reason");
    }

    @Test
    void convergeFailureIsFailSoft() {
        givenPostAuthor(AUTHOR_ID);
        when(userService.requireActiveUser(OPERATOR_ID)).thenReturn(brief(OPERATOR_ID, UserRole.MODERATOR));
        when(userService.roleOf(AUTHOR_ID)).thenReturn(UserRole.USER);
        when(reportService.convergeByTargetModeration(any(), any(), any(), any()))
                .thenThrow(new RuntimeException("收敛远端故障"));

        assertThatCode(() -> moderationService.hidePost(OPERATOR_ID, POST_ID, true, "reason"))
                .doesNotThrowAnyException();

        verify(handler).applyFlag(POST_ID, ModerationTargetHandler.Flag.HIDE, true);
        verify(reportService).convergeByTargetModeration(any(), any(), any(), any());
    }
}
