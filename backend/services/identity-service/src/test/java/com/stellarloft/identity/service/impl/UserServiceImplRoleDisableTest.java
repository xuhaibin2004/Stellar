package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.ReputationLog;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.listener.BadgeEvaluationEvent;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserTechTagMapper;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserPunishmentExpiryService;
import com.stellarloft.identity.service.UserTokenService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色升降 / DISABLED 启停 / 人工调分的守卫链与不变量（Mockito 层）。
 *
 * <p>覆盖 10.2 验收：操作者非 ADMIN → 403；自改 / 自停 / 自调 → 10001；末位活跃 ADMIN
 * 降级 / 停用 → 403 或 20005；BANNED 经 enable 恢复 → 20005；disable 清空
 * banned_until / muted_until 并吊销全部令牌；调分按 0 下限截断且 applied==0 不写流水行。
 * 真实 SQL 语义由 {@code UserServiceImplAdminSqlTest} 在 H2 层验证。
 */
class UserServiceImplRoleDisableTest {

    private static final long ADMIN_ID = 1L;
    private static final long TARGET_ID = 2L;

    @BeforeAll
    static void initEntityMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, ReputationLog.class);
    }

    private UserMapper userMapper;
    private ReputationLogMapper reputationLogMapper;
    private UserTokenService userTokenService;
    private UserSnapshotCache userSnapshotCache;
    private ApplicationEventPublisher eventPublisher;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        reputationLogMapper = mock(ReputationLogMapper.class);
        userTokenService = mock(UserTokenService.class);
        userSnapshotCache = mock(UserSnapshotCache.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new UserServiceImpl(userMapper, mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class), reputationLogMapper, mock(BadgeService.class),
                eventPublisher, mock(BlockService.class), userTokenService, userSnapshotCache,
                mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
        when(userMapper.selectById(ADMIN_ID)).thenReturn(activeAdmin(ADMIN_ID));
        when(userMapper.selectById(TARGET_ID)).thenReturn(activeUser(TARGET_ID));
    }

    // ===== 角色升降 =====

    @Test
    void operatorMustBeActiveAdmin() {
        User plainOperator = activeUser(3L);
        when(userMapper.selectById(3L)).thenReturn(plainOperator);
        assertThatThrownBy(() -> service.updateRole(3L, TARGET_ID, "MODERATOR"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void operatorMustBeActiveNotJustAdmin() {
        User disabledAdmin = activeAdmin(3L);
        disabledAdmin.setStatus(User.STATUS_DISABLED);
        when(userMapper.selectById(3L)).thenReturn(disabledAdmin);
        assertThatThrownBy(() -> service.updateRole(3L, TARGET_ID, "MODERATOR"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void roleChangeRejectsSelfAndUnknownRole() {
        assertThatThrownBy(() -> service.updateRole(ADMIN_ID, ADMIN_ID, "MODERATOR"))
                .isInstanceOf(BizException.class)
                .hasMessage("不能修改自己的角色");
        assertThatThrownBy(() -> service.updateRole(ADMIN_ID, TARGET_ID, "SUPER_ADMIN"))
                .isInstanceOf(BizException.class)
                .hasMessage("角色仅支持 USER / MODERATOR / ADMIN");
        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void roleChangeRejectsMissingOrInactiveTarget() {
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(null);
        assertThatThrownBy(() -> service.updateRole(ADMIN_ID, TARGET_ID, "MODERATOR"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        User banned = activeUser(TARGET_ID);
        banned.setStatus(User.STATUS_BANNED);
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(banned);
        assertThatThrownBy(() -> service.updateRole(ADMIN_ID, TARGET_ID, "MODERATOR"))
                .isInstanceOf(BizException.class)
                .hasMessage("非正常状态账号不可调整角色");
    }

    @Test
    void roleChangeIsIdempotentWithoutRevocation() {
        User moderator = activeUser(TARGET_ID);
        moderator.setRole(User.ROLE_MODERATOR);
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(moderator);

        service.updateRole(ADMIN_ID, TARGET_ID, "moderator");

        verify(userMapper, never()).update(any(), any());
        verify(userTokenService, never()).revokeAllByUserId(any());
        verify(userSnapshotCache, never()).evictAfterCommit(any());
    }

    @Test
    void demotingLastActiveAdminIsRejected() {
        User admin = activeAdmin(TARGET_ID);
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(admin);
        when(userMapper.selectActiveAdminIdsForUpdate()).thenReturn(List.of(TARGET_ID));

        assertThatThrownBy(() -> service.updateRole(ADMIN_ID, TARGET_ID, "USER"))
                .isInstanceOf(BizException.class)
                .hasMessage("系统至少需保留一名正常状态管理员")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void promotionRevokesAllTokensAndEvictsBothCaches() {
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(activeUser(TARGET_ID));
        when(userMapper.selectById(TARGET_ID)).thenReturn(activeUser(TARGET_ID));
        when(userMapper.update(any(), any())).thenReturn(1);

        service.updateRole(ADMIN_ID, TARGET_ID, "MODERATOR");

        // 角色变更必清 JWT（min_iat 踢下线）与双侧缓存——10.2 验收硬断言
        verify(userTokenService).revokeAllByUserId(TARGET_ID);
        verify(userSnapshotCache).evictAfterCommit(TARGET_ID);
        verify(userSnapshotCache).evictUsernameIndexAfterCommit();
    }

    // ===== DISABLED 停用 / 启用 =====

    @Test
    void disableRejectsSelfAndAdminTarget() {
        assertThatThrownBy(() -> service.disableUser(ADMIN_ID, ADMIN_ID, "自停"))
                .isInstanceOf(BizException.class)
                .hasMessage("不能停用自己");

        User admin = activeAdmin(TARGET_ID);
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(admin);
        assertThatThrownBy(() -> service.disableUser(ADMIN_ID, TARGET_ID, "想停管理员"))
                .isInstanceOf(BizException.class)
                .hasMessage("管理员账号不可停用，请先降级角色")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void disableRejectsBlankReason() {
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(activeUser(TARGET_ID));
        assertThatThrownBy(() -> service.disableUser(ADMIN_ID, TARGET_ID, "   "))
                .isInstanceOf(BizException.class)
                .hasMessage("处罚原因须为 1-255 个字符");
        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void disableClearsPunishmentExpiryAndRevokesTokens() {
        User banned = activeUser(TARGET_ID);
        banned.setStatus(User.STATUS_BANNED);
        banned.setBannedUntil(java.time.LocalDateTime.now().plusDays(3));
        banned.setMutedUntil(java.time.LocalDateTime.now().plusDays(1));
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(banned);
        when(userMapper.update(any(), any())).thenReturn(1);

        service.disableUser(ADMIN_ID, TARGET_ID, "长期灌水");

        // 10.2 验收：DISABLED 不携带任何处罚到期时间——banned_until / muted_until 双清的
        // 列级断言在 UserServiceImplAdminSqlTest 用真实 SQL 验证，这里验证踢下线与缓存清理
        verify(userMapper).update(any(), any());
        verify(userTokenService).revokeAllByUserId(TARGET_ID);
        verify(userSnapshotCache).evictAfterCommit(TARGET_ID);
        verify(userSnapshotCache).evictUsernameIndexAfterCommit();
    }

    @Test
    void disablingAlreadyDisabledUserOnlyUpdatesReasonWithoutRevocation() {
        User disabled = activeUser(TARGET_ID);
        disabled.setStatus(User.STATUS_DISABLED);
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(disabled);
        when(userMapper.update(any(), any())).thenReturn(1);

        service.disableUser(ADMIN_ID, TARGET_ID, "更新停用理由");

        verify(userMapper).update(any(), any());
        verify(userTokenService, never()).revokeAllByUserId(any());
        verify(userSnapshotCache, never()).evictAfterCommit(any());
    }

    @Test
    void enableNeverRestoresBannedAccounts() {
        User banned = activeUser(TARGET_ID);
        banned.setStatus(User.STATUS_BANNED);
        banned.setBannedUntil(java.time.LocalDateTime.now().plusDays(3));
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(banned);

        // 10.2 验收：BANNED 调 enable → 409/20005，绝不误解封
        assertThatThrownBy(() -> service.enableUser(ADMIN_ID, TARGET_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("封禁账号请使用解封接口，不可直接启用")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(userMapper, never()).update(any(), any());
        verify(userTokenService, never()).revokeAllByUserId(any());
    }

    @Test
    void enableIsIdempotentForActiveUsers() {
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(activeUser(TARGET_ID));

        service.enableUser(ADMIN_ID, TARGET_ID);

        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void enableClearsAllPunishmentFieldsWithoutRevocation() {
        User disabled = activeUser(TARGET_ID);
        disabled.setStatus(User.STATUS_DISABLED);
        disabled.setPunishReason("长期灌水");
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(disabled);
        when(userMapper.update(any(), any())).thenReturn(1);

        service.enableUser(ADMIN_ID, TARGET_ID);

        verify(userMapper).update(any(), any());
        verify(userSnapshotCache).evictAfterCommit(TARGET_ID);
        verify(userSnapshotCache).evictUsernameIndexAfterCommit();
        verify(userTokenService, never()).revokeAllByUserId(any());
    }

    // ===== 人工调分 =====

    @Test
    void reputationAdjustRejectsSelfZeroDeltaAndMissingTarget() {
        when(userMapper.selectByIdForUpdate(TARGET_ID)).thenReturn(activeUser(TARGET_ID));
        assertThatThrownBy(() -> service.adjustReputationByAdmin(ADMIN_ID, ADMIN_ID, 10, "刷分"))
                .isInstanceOf(BizException.class)
                .hasMessage("不能对自己调分");
        assertThatThrownBy(() -> service.adjustReputationByAdmin(ADMIN_ID, TARGET_ID, 0, "刷分"))
                .isInstanceOf(BizException.class)
                .hasMessage("调分值不能为 0");
        when(userMapper.selectReputationForUpdate(TARGET_ID)).thenReturn(null);
        assertThatThrownBy(() -> service.adjustReputationByAdmin(ADMIN_ID, TARGET_ID, -10, "刷分"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verify(reputationLogMapper, never()).insert(any(ReputationLog.class));
    }

    @Test
    void negativeAdjustmentTruncatesAtZeroFloorAndWritesOperatorTrail() {
        when(userMapper.selectReputationForUpdate(TARGET_ID)).thenReturn(10);
        when(userMapper.adjustReputation(eq(TARGET_ID), anyInt())).thenReturn(1);

        AdminReputationAdjustResponse response = service.adjustReputationByAdmin(ADMIN_ID, TARGET_ID, -50, "刷分处罚");

        // 10.2 验收：声望 10 调 -50 → appliedDelta=-10、currentReputation=0
        assertThat(response.previousReputation()).isEqualTo(10);
        assertThat(response.nominalDelta()).isEqualTo(-50);
        assertThat(response.appliedDelta()).isEqualTo(-10);
        assertThat(response.currentReputation()).isZero();
        assertThat(response.currentLevel()).isEqualTo(ReputationLevel.of(0));

        ArgumentCaptor<ReputationLog> captor = ArgumentCaptor.forClass(ReputationLog.class);
        verify(reputationLogMapper).insert(captor.capture());
        ReputationLog entry = captor.getValue();
        assertThat(entry.getAction()).isEqualTo("ADMIN_ADJUST");
        assertThat(entry.getDelta()).isEqualTo(-10);
        assertThat(entry.getTargetType()).isEqualTo("USER");
        assertThat(entry.getTargetId()).isEqualTo(TARGET_ID);
        assertThat(entry.getOperatorId()).isEqualTo(ADMIN_ID);
        assertThat(entry.getReason()).isEqualTo("刷分处罚");
        verify(userMapper).adjustReputation(TARGET_ID, -10);
        verify(userSnapshotCache).evictAfterCommit(TARGET_ID);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void adjustmentBeyondZeroFloorWritesNoLedgerRow() {
        when(userMapper.selectReputationForUpdate(TARGET_ID)).thenReturn(0);

        AdminReputationAdjustResponse response = service.adjustReputationByAdmin(ADMIN_ID, TARGET_ID, -20, "再扣");

        // 10.2 验收：appliedDelta=0 时不新增 t_reputation_log 行（SUM(delta)==reputation 不变量）
        assertThat(response.appliedDelta()).isZero();
        assertThat(response.currentReputation()).isZero();
        verify(userMapper, never()).adjustReputation(any(), anyInt());
        verify(reputationLogMapper, never()).insert(any(ReputationLog.class));
        verify(userSnapshotCache, never()).evictAfterCommit(any());
    }

    @Test
    void positiveAdjustmentTriggersBadgeEvaluation() {
        when(userMapper.selectReputationForUpdate(TARGET_ID)).thenReturn(400);
        when(userMapper.adjustReputation(eq(TARGET_ID), anyInt())).thenReturn(1);

        AdminReputationAdjustResponse response = service.adjustReputationByAdmin(ADMIN_ID, TARGET_ID, 600, "活动奖励");

        assertThat(response.appliedDelta()).isEqualTo(600);
        assertThat(response.currentReputation()).isEqualTo(1000);
        // 10.2 验收：+600 自动评估徽章（REPUTATION_500 门槛）
        verify(eventPublisher).publishEvent(any(BadgeEvaluationEvent.class));
    }

    // ===== helpers =====

    private static User activeAdmin(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("admin" + id);
        user.setRole(User.ROLE_ADMIN);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }

    private static User activeUser(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        user.setRole(User.ROLE_USER);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }
}
