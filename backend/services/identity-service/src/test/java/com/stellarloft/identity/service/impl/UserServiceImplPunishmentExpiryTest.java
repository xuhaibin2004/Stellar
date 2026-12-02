package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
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
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 惰性到期解除路径的并发正确性。
 *
 * <p>核心不变式：{@code expireXxxIfNeeded} 返回 false 时<b>绝不能</b>在内存里假定已恢复，
 * 必须重读数据库；否则「读到期 → 管理员续期 → 写失败」这个窗口里会放行新处罚。
 */
class UserServiceImplPunishmentExpiryTest {

    private static final LocalDateTime PAST = LocalDateTime.of(2020, 1, 1, 0, 0);
    private static final LocalDateTime FUTURE = LocalDateTime.of(2099, 1, 1, 0, 0);

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
    }

    private UserMapper userMapper;
    private UserPunishmentExpiryService expiryService;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        expiryService = mock(UserPunishmentExpiryService.class);
        service = new UserServiceImpl(
                userMapper,
                mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class),
                mock(ReputationLogMapper.class),
                mock(BadgeService.class),
                mock(ApplicationEventPublisher.class),
                mock(BlockService.class),
                mock(UserTokenService.class),
                mock(UserSnapshotCache.class),
                expiryService,
                mock(SensitiveContentGuard.class));
    }

    // ===== 惰性解封 =====

    @Test
    void lazyUnbanAllowsLoginWhenThisCallIsTheWinner() {
        User expired = banned(7L, PAST);
        when(userMapper.selectById(7L)).thenReturn(expired);
        when(expiryService.expireBanIfNeeded(7L)).thenReturn(true);

        assertThatCode(() -> service.requireLoginAllowed(7L)).doesNotThrowAnyException();
    }

    @Test
    void lazyUnbanRereadsAndStillRejectsWhenAnotherWriterRenewedTheBan() {
        User expired = banned(7L, PAST);
        User renewed = banned(7L, FUTURE);
        when(userMapper.selectById(7L)).thenReturn(expired, renewed);
        // 条件更新影响 0 行：并发下管理员刚好续期封禁（或改成 DISABLED）
        when(expiryService.expireBanIfNeeded(7L)).thenReturn(false);

        assertThatThrownBy(() -> service.requireLoginAllowed(7L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions
                        .assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_DISABLED));
    }

    @Test
    void lazyUnbanRereadsAndRejectsWhenAccountBecameDisabled() {
        User expired = banned(7L, PAST);
        User disabled = user(7L, User.STATUS_DISABLED);
        when(userMapper.selectById(7L)).thenReturn(expired, disabled);
        when(expiryService.expireBanIfNeeded(7L)).thenReturn(false);

        assertThatThrownBy(() -> service.requireActiveUser(7L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions
                        .assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_DISABLED));
    }

    @Test
    void permanentBanNeverTriggersExpiry() {
        User permanent = banned(7L, null);
        when(userMapper.selectById(7L)).thenReturn(permanent);

        assertThatThrownBy(() -> service.requireLoginAllowed(7L)).isInstanceOf(BizException.class);

        verify(expiryService, never()).expireBanIfNeeded(7L);
    }

    // ===== 惰性解禁 =====

    @Test
    void expiredMuteAllowsContentCreationWhenThisCallIsTheWinner() {
        User muted = muted(9L, PAST);
        when(userMapper.selectById(9L)).thenReturn(muted);
        when(expiryService.expireMuteIfNeeded(9L)).thenReturn(true);

        assertThatCode(() -> service.assertCanCreateContent(9L)).doesNotThrowAnyException();
    }

    @Test
    void expiredMuteRereadsAndRejectsWhenAnotherWriterRenewedIt() {
        User expired = muted(9L, PAST);
        User renewed = muted(9L, FUTURE);
        when(userMapper.selectById(9L)).thenReturn(expired, renewed);
        when(expiryService.expireMuteIfNeeded(9L)).thenReturn(false);

        assertThatThrownBy(() -> service.assertCanCreateContent(9L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions
                        .assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_MUTED));
    }

    @Test
    void expiredMuteRereadsAndAllowsWhenAnotherWriterAlreadyLiftedIt() {
        User expired = muted(9L, PAST);
        User lifted = user(9L, User.STATUS_ACTIVE);
        when(userMapper.selectById(9L)).thenReturn(expired, lifted);
        when(expiryService.expireMuteIfNeeded(9L)).thenReturn(false);

        assertThatCode(() -> service.assertCanCreateContent(9L)).doesNotThrowAnyException();
    }

    @Test
    void activeMuteStillRejectsWithDeadlineInMessage() {
        User active = muted(9L, FUTURE);
        when(userMapper.selectById(9L)).thenReturn(active);

        assertThatThrownBy(() -> service.assertCanCreateContent(9L))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("禁言至");

        verify(expiryService, never()).expireMuteIfNeeded(9L);
    }

    @Test
    void unmutedUserSkipsTheExpiryCallEntirely() {
        when(userMapper.selectById(9L)).thenReturn(user(9L, User.STATUS_ACTIVE));

        assertThatCode(() -> service.assertCanCreateContent(9L)).doesNotThrowAnyException();

        verify(expiryService, never()).expireMuteIfNeeded(9L);
    }

    private static User banned(long id, LocalDateTime until) {
        User user = user(id, User.STATUS_BANNED);
        user.setBannedUntil(until);
        user.setPunishReason("spam");
        return user;
    }

    private static User muted(long id, LocalDateTime until) {
        User user = user(id, User.STATUS_ACTIVE);
        user.setMutedUntil(until);
        user.setPunishReason("flame");
        return user;
    }

    private static User user(long id, String status) {
        User user = new User();
        user.setId(id);
        user.setUsername("u" + id);
        user.setRole(User.ROLE_USER);
        user.setStatus(status);
        return user;
    }
}
