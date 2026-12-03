package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code UserServiceImpl#punishmentStatus} 的单元测试：申诉系统内部口径的实时处罚态查询
 * （{@code GET /internal/users/{userId}/punishment-status}）——不走缓存，先惰性到期检查，再读最新状态。
 */
class UserServiceImplPunishmentStatusTest {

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

    @Test
    void activeBannedUserWithFutureDeadlineReturnsBannedSnapshot() {
        User banned = banned(7L, FUTURE);
        when(userMapper.selectById(7L)).thenReturn(banned);

        UserPunishmentSnapshot snapshot = service.punishmentStatus(7L);

        assertThat(snapshot.userId()).isEqualTo(7L);
        assertThat(snapshot.status()).isEqualTo(User.STATUS_BANNED);
        assertThat(snapshot.bannedUntil()).isEqualTo(FUTURE);
        assertThat(snapshot.punishReason()).isEqualTo("spam");
        verify(expiryService, never()).expireBanIfNeeded(7L);
    }

    @Test
    void expiredBanIsLazilyLiftedBeforeReturningStatus() {
        User expired = banned(7L, PAST);
        when(userMapper.selectById(7L)).thenReturn(expired);
        when(expiryService.expireBanIfNeeded(7L)).thenReturn(true);

        UserPunishmentSnapshot snapshot = service.punishmentStatus(7L);

        assertThat(snapshot.status()).isEqualTo(User.STATUS_ACTIVE);
        assertThat(snapshot.bannedUntil()).isNull();
        assertThat(snapshot.mutedUntil()).isNull();
        assertThat(snapshot.punishReason()).isNull();
    }

    @Test
    void activeUserWithFutureMuteDeadlineReturnsMutedSnapshot() {
        User muted = muted(9L, FUTURE);
        when(userMapper.selectById(9L)).thenReturn(muted);

        UserPunishmentSnapshot snapshot = service.punishmentStatus(9L);

        assertThat(snapshot.status()).isEqualTo(User.STATUS_ACTIVE);
        assertThat(snapshot.mutedUntil()).isEqualTo(FUTURE);
        assertThat(snapshot.punishReason()).isEqualTo("flame");
        verify(expiryService, never()).expireMuteIfNeeded(9L);
    }

    @Test
    void expiredMuteIsLazilyLiftedBeforeReturningStatus() {
        User expired = muted(9L, PAST);
        User lifted = user(9L, User.STATUS_ACTIVE);
        when(userMapper.selectById(9L)).thenReturn(expired, lifted);
        when(expiryService.expireMuteIfNeeded(9L)).thenReturn(true);

        UserPunishmentSnapshot snapshot = service.punishmentStatus(9L);

        assertThat(snapshot.status()).isEqualTo(User.STATUS_ACTIVE);
        assertThat(snapshot.mutedUntil()).isNull();
    }

    @Test
    void expiredMuteRaceRereadsLatestStateInsteadOfAssuming() {
        User expired = muted(9L, PAST);
        // 并发下已被其他管理员改为封禁：绝不能假定禁言已解除
        User renewedAsBanned = banned(9L, FUTURE);
        when(userMapper.selectById(9L)).thenReturn(expired, renewedAsBanned);
        when(expiryService.expireMuteIfNeeded(9L)).thenReturn(false);

        UserPunishmentSnapshot snapshot = service.punishmentStatus(9L);

        assertThat(snapshot.status()).isEqualTo(User.STATUS_BANNED);
        assertThat(snapshot.bannedUntil()).isEqualTo(FUTURE);
    }

    @Test
    void permanentBanNeverTriggersMuteExpiryCheck() {
        User permanent = banned(7L, null);
        when(userMapper.selectById(7L)).thenReturn(permanent);

        UserPunishmentSnapshot snapshot = service.punishmentStatus(7L);

        assertThat(snapshot.status()).isEqualTo(User.STATUS_BANNED);
        assertThat(snapshot.bannedUntil()).isNull();
        verify(expiryService, never()).expireMuteIfNeeded(7L);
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
