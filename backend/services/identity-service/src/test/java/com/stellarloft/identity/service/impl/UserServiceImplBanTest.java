package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceImplBanTest {

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
    }

    private UserMapper userMapper;
    private UserTokenService userTokenService;
    private UserSnapshotCache userSnapshotCache;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        userTokenService = mock(UserTokenService.class);
        userSnapshotCache = mock(UserSnapshotCache.class);
        service = new UserServiceImpl(
                userMapper,
                mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class),
                mock(ReputationLogMapper.class),
                mock(BadgeService.class),
                mock(ApplicationEventPublisher.class),
                mock(BlockService.class),
                userTokenService,
                userSnapshotCache,
                mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
        when(userMapper.selectById(1L)).thenReturn(admin(1L));
        when(userMapper.selectById(2L)).thenReturn(user(2L));
    }

    @Test
    void banRevokesAllRefreshAndAccessTokens() {
        when(userMapper.update(any(), any())).thenReturn(1);

        service.ban(1L, 2L, 7, "spam");

        verify(userTokenService).revokeAllByUserId(2L);
        verify(userSnapshotCache).evictAfterCommit(2L);
        verify(userSnapshotCache).evictUsernameIndexAfterCommit();
    }

    @Test
    void banFailsClosedWhenRevocationFails() {
        when(userMapper.update(any(), any())).thenReturn(1);
        doThrow(new IllegalStateException("db down")).when(userTokenService).revokeAllByUserId(2L);

        assertThatThrownBy(() -> service.ban(1L, 2L, 7, "spam"))
                .isInstanceOf(IllegalStateException.class);
        verify(userSnapshotCache, never()).evictAfterCommit(2L);
    }

    @Test
    void muteRejectsBannedTargetToKeepSinglePunishReason() {
        User banned = user(2L);
        banned.setStatus(User.STATUS_BANNED);
        banned.setBannedUntil(java.time.LocalDateTime.now().plusDays(3));
        when(userMapper.selectById(2L)).thenReturn(banned);

        assertThatThrownBy(() -> service.mute(1L, 2L, 7, "spam"))
                .isInstanceOf(com.stellarloft.common.api.BizException.class)
                .satisfies(e -> assertThat(((com.stellarloft.common.api.BizException) e).getErrorCode())
                        .isEqualTo(com.stellarloft.common.api.ErrorCode.STATE_NOT_ALLOWED));

        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void muteRejectsDisabledTarget() {
        User disabled = user(2L);
        disabled.setStatus(User.STATUS_DISABLED);
        when(userMapper.selectById(2L)).thenReturn(disabled);

        assertThatThrownBy(() -> service.mute(1L, 2L, 7, "spam"))
                .isInstanceOf(com.stellarloft.common.api.BizException.class);

        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void muteFailsWhenConcurrentBanChangedTheStatusFirst() {
        when(userMapper.update(any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.mute(1L, 2L, 7, "spam"))
                .isInstanceOf(com.stellarloft.common.api.BizException.class)
                .hasMessageContaining("账号状态已变化");
    }

    @Test
    void muteSucceedsForActiveTarget() {
        when(userMapper.update(any(), any())).thenReturn(1);

        service.mute(1L, 2L, 7, "spam");

        verify(userMapper).update(any(), any());
    }

    private static User admin(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("admin");
        user.setRole(User.ROLE_ADMIN);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("target");
        user.setRole(User.ROLE_USER);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }
}
