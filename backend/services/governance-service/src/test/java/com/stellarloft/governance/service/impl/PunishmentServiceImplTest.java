package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 处罚编排的新增动作回归：角色升降 / DISABLED 启停 / 人工调分的审计文案与远端调用编排。
 *
 * <p>审计模板 mock 直通远端动作（与 {@link ModerationServiceImplTest} 同口径）：
 * 7 参重载执行远端 Supplier；8 参重载额外捕获「结果化终态文案」函数，
 * 由测试手动 apply 远端结果断言最终文案（模板内部在 markSuccess 时才 apply）。
 */
@ExtendWith(MockitoExtension.class)
class PunishmentServiceImplTest {

    private static final Long OPERATOR_ID = 9L;
    private static final Long TARGET_ID = 7L;

    @Mock
    private UserFacade userService;
    @Mock
    private ModerationAuditTemplate auditTemplate;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private PunishmentServiceImpl service;

    /** 8 参重载捕获到的终态文案函数，按调用顺序存放 */
    private final List<Function<AdminReputationAdjustResponse, String>> finalDetailFns = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new PunishmentServiceImpl(userService, auditTemplate, eventPublisher);
        lenient().when(auditTemplate.execute(any(), any(), any(), any(), any(), any(Supplier.class), any()))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(5)).get());
        lenient().when(auditTemplate.execute(any(), any(), any(), any(), anyString(), any(Function.class),
                        any(Supplier.class), any()))
                .thenAnswer(inv -> {
                    finalDetailFns.add(inv.getArgument(5));
                    return ((Supplier<?>) inv.getArgument(6)).get();
                });
    }

    @Test
    void changeRoleAuditsOldToNewRoleWithReason() {
        when(userService.roleOf(TARGET_ID)).thenReturn("USER");

        service.changeRole(OPERATOR_ID, TARGET_ID, "MODERATOR", "提权");

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditTemplate).execute(eq(OPERATOR_ID), eq(ModerationAction.USER_ROLE_CHANGE),
                eq(ReportTargetType.USER), eq(TARGET_ID), detail.capture(), any(Supplier.class), any());
        assertThat(detail.getValue()).isEqualTo("USER -> MODERATOR：提权");
        // 远端动作经 thenAnswer 直通执行
        verify(userService).updateRole(OPERATOR_ID, TARGET_ID, "MODERATOR");
    }

    @Test
    void disableUserAuditsReasonDetail() {
        service.disableUser(OPERATOR_ID, TARGET_ID, "长期灌水");

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditTemplate).execute(eq(OPERATOR_ID), eq(ModerationAction.USER_DISABLE),
                eq(ReportTargetType.USER), eq(TARGET_ID), detail.capture(), any(Supplier.class), any());
        assertThat(detail.getValue()).isEqualTo("停用账号：长期灌水");
        verify(userService).disableUser(OPERATOR_ID, TARGET_ID, "长期灌水");
    }

    @Test
    void enableUserAuditsPlainDetail() {
        service.enableUser(OPERATOR_ID, TARGET_ID);

        verify(auditTemplate).execute(eq(OPERATOR_ID), eq(ModerationAction.USER_ENABLE),
                eq(ReportTargetType.USER), eq(TARGET_ID), eq("启用账号"), any(Supplier.class), isNull());
        verify(userService).enableUser(OPERATOR_ID, TARGET_ID);
    }

    @Test
    void adjustReputationDetailReflectsAppliedDelta() {
        AdminReputationAdjustResponse applied = new AdminReputationAdjustResponse(7L, 10, -50, -10, 0,
                ReputationLevel.L1);
        when(userService.adjustReputationByAdmin(OPERATOR_ID, TARGET_ID, -50, "刷分处罚")).thenReturn(applied);

        AdminReputationAdjustResponse result = service.adjustReputation(OPERATOR_ID, TARGET_ID, -50, "刷分处罚");

        assertThat(result).isSameAs(applied);
        assertThat(finalDetailFns.get(0).apply(applied))
                .isEqualTo("人工调分 nominal=-50（实际 applied=-10）：刷分处罚");

        // 第二次：声望不足截断 applied=0，终态文案明确写「实际 applied=0」
        AdminReputationAdjustResponse truncated = new AdminReputationAdjustResponse(7L, 10, -50, 0, 10,
                ReputationLevel.L1);
        service.adjustReputation(OPERATOR_ID, TARGET_ID, -50, "刷分处罚");
        assertThat(finalDetailFns.get(1).apply(truncated)).contains("实际 applied=0");

        verify(auditTemplate, times(2)).execute(eq(OPERATOR_ID), eq(ModerationAction.USER_REPUTATION_ADJUST),
                eq(ReportTargetType.USER), eq(TARGET_ID), eq("人工调分 delta=-50：刷分处罚"),
                any(Function.class), any(Supplier.class), any());
        verify(userService, times(2)).adjustReputationByAdmin(OPERATOR_ID, TARGET_ID, -50, "刷分处罚");
    }

    @Test
    void roleOfFailurePropagates() {
        when(userService.roleOf(TARGET_ID)).thenThrow(new BizException(ErrorCode.FORBIDDEN, "无权限"));

        BizException error = assertThrows(BizException.class,
                () -> service.changeRole(OPERATOR_ID, TARGET_ID, "MODERATOR", "提权"));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verifyNoInteractions(auditTemplate);
        verify(userService, never()).updateRole(any(), any(), any());
    }
}
