package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.ReputationLog;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.entity.UserTechTag;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserTechTagMapper;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserPunishmentExpiryService;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.identity.vo.UserProfileResponse;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserServiceImplBlockVisibilityTest {

    private static final long VIEWER = 10L;
    private static final long TARGET = 20L;

    @BeforeAll
    static void initEntityMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, UserTechTag.class);
        TableInfoHelper.initTableInfo(assistant, UserFollow.class);
        TableInfoHelper.initTableInfo(assistant, ReputationLog.class);
    }

    private UserMapper userMapper;
    private UserTechTagMapper userTechTagMapper;
    private UserFollowMapper userFollowMapper;
    private ReputationLogMapper reputationLogMapper;
    private BlockService blockService;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        userTechTagMapper = mock(UserTechTagMapper.class);
        userFollowMapper = mock(UserFollowMapper.class);
        reputationLogMapper = mock(ReputationLogMapper.class);
        blockService = mock(BlockService.class);
        service = new UserServiceImpl(
                userMapper,
                userTechTagMapper,
                userFollowMapper,
                reputationLogMapper,
                mock(BadgeService.class),
                mock(ApplicationEventPublisher.class),
                blockService,
                mock(UserTokenService.class),
                mock(UserSnapshotCache.class),
                mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
    }

    @ParameterizedTest
    @EnumSource(value = BlockDirection.class, names = {"BLOCKED_BY_TARGET", "MUTUAL"})
    void publicProfileRejectsBlockedByTargetBeforeLoadingDerivedData(BlockDirection direction) {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(direction);

        assertThatThrownBy(() -> service.getPublicProfile(TARGET, VIEWER))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已限制查看主页")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        InOrder order = inOrder(userMapper, blockService);
        order.verify(userMapper).selectById(TARGET);
        order.verify(blockService).checkDirection(VIEWER, TARGET);
        verifyNoInteractions(userTechTagMapper);
        verifyNoInteractions(userFollowMapper);
    }

    @Test
    void publicProfileReturnsRedactedShellWhenViewerBlockedTarget() {
        User target = user(TARGET);
        target.setBio("private bio");
        target.setPostCount(9);
        target.setAnswerCount(8);
        target.setQuestionCount(7);
        target.setLikeReceivedCount(6);
        target.setFollowerCount(5);
        target.setFollowingCount(4);
        target.setReputation(500);
        when(userMapper.selectById(TARGET)).thenReturn(target);
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(BlockDirection.BLOCKED_BY_ACTOR);

        UserProfileResponse profile = service.getPublicProfile(TARGET, VIEWER);

        assertThat(profile.id()).isEqualTo(TARGET);
        assertThat(profile.username()).isEqualTo("user20");
        assertThat(profile.nickname()).isEqualTo("nick20");
        assertThat(profile.avatarUrl()).isEqualTo("/avatar20.png");
        assertThat(profile.role()).isEqualTo(User.ROLE_USER);
        assertThat(profile.createdAt()).isEqualTo(target.getCreatedAt());
        assertThat(profile.blocked()).isTrue();
        assertThat(profile.followed()).isFalse();
        assertThat(profile.bio()).isNull();
        assertThat(profile.techTags()).isEmpty();
        assertThat(profile.postCount()).isNull();
        assertThat(profile.answerCount()).isNull();
        assertThat(profile.questionCount()).isNull();
        assertThat(profile.likeReceivedCount()).isNull();
        assertThat(profile.followerCount()).isNull();
        assertThat(profile.followingCount()).isNull();
        assertThat(profile.reputation()).isNull();
        assertThat(profile.level()).isNull();
        assertThat(profile.levelName()).isNull();
        assertThat(profile.nextLevelReputation()).isNull();
        verifyNoInteractions(userTechTagMapper);
        verifyNoInteractions(userFollowMapper);
    }

    @Test
    void publicProfileKeepsNormalViewWhenNoBlockExists() {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(BlockDirection.NONE);
        when(userTechTagMapper.selectList(any())).thenReturn(List.of());
        when(userFollowMapper.selectCount(any())).thenReturn(1L);

        UserProfileResponse profile = service.getPublicProfile(TARGET, VIEWER);

        assertThat(profile.blocked()).isFalse();
        assertThat(profile.followed()).isTrue();
        assertThat(profile.bio()).isEqualTo("bio20");
        assertThat(profile.techTags()).isEmpty();
        verify(blockService).checkDirection(VIEWER, TARGET);
    }

    @Test
    void guestAndSelfBypassDirectionCheck() {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(userTechTagMapper.selectList(any())).thenReturn(List.of());
        when(userFollowMapper.selectCount(any())).thenReturn(0L);

        UserProfileResponse guestView = service.getPublicProfile(TARGET, null);
        UserProfileResponse selfView = service.getPublicProfile(TARGET, TARGET);

        assertThat(guestView.blocked()).isFalse();
        assertThat(selfView.blocked()).isFalse();
        verify(blockService, never()).checkDirection(any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = BlockDirection.class, names = {"BLOCKED_BY_TARGET", "MUTUAL"})
    void byUsernameRejectsBlockedByTarget(BlockDirection direction) {
        when(userMapper.selectOne(any())).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(direction);

        assertThatThrownBy(() -> service.findPublicBriefByUsername("user20", VIEWER))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已限制查看主页")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void byUsernameReturnsBriefWhenViewerBlockedTarget() {
        when(userMapper.selectOne(any())).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(BlockDirection.BLOCKED_BY_ACTOR);

        UserBrief brief = service.findPublicBriefByUsername("user20", VIEWER);

        assertThat(brief.id()).isEqualTo(TARGET);
        assertThat(brief.username()).isEqualTo("user20");
    }

    @Test
    void notFoundWinsBeforeDirectionCheckForEveryPublicRead() {
        when(userMapper.selectById(TARGET)).thenReturn(null);
        when(userMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.getPublicProfile(TARGET, VIEWER))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.findPublicBriefByUsername("user20", VIEWER))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.pageReputationLogs(TARGET, 1, 10, VIEWER))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        verify(blockService, never()).checkDirection(any(), any());
        verify(userTechTagMapper, never()).selectList(any());
        verify(reputationLogMapper, never()).selectPage(any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = BlockDirection.class, names = {
            "BLOCKED_BY_TARGET", "BLOCKED_BY_ACTOR", "MUTUAL"})
    void reputationLogsRejectAnyBlockDirection(BlockDirection direction) {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(direction);

        assertThatThrownBy(() -> service.pageReputationLogs(TARGET, 1, 10, VIEWER))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已限制查看声望明细")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        verify(reputationLogMapper, never()).selectPage(any(), any());
    }

    @Test
    void reputationLogsKeepNormalViewWhenNoBlockExists() {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(BlockDirection.NONE);
        Page<ReputationLog> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(reputationLogMapper.selectPage(any(), any())).thenReturn(page);

        var result = service.pageReputationLogs(TARGET, 1, 10, VIEWER);

        assertThat(result.list()).isEmpty();
        assertThat(result.total()).isZero();
        verify(blockService).checkDirection(VIEWER, TARGET);
    }

    @Test
    void legacyReputationSignatureDelegatesAsGuest() {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        Page<ReputationLog> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(reputationLogMapper.selectPage(any(), any())).thenReturn(page);

        service.pageReputationLogs(TARGET, 1, 10);

        verify(blockService, never()).checkDirection(anyLong(), anyLong());
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        user.setNickname("nick" + id);
        user.setAvatarUrl("/avatar" + id + ".png");
        user.setBio("bio" + id);
        user.setRole(User.ROLE_USER);
        user.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        return user;
    }
}
