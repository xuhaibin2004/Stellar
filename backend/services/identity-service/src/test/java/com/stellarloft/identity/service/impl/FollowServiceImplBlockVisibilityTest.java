package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FollowServiceImplBlockVisibilityTest {

    private static final long VIEWER = 10L;
    private static final long TARGET = 20L;

    @BeforeAll
    static void initEntityMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, UserFollow.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
    }

    private UserFollowMapper userFollowMapper;
    private UserMapper userMapper;
    private UserService userService;
    private BlockService blockService;
    private FollowServiceImpl service;

    @BeforeEach
    void setUp() {
        userFollowMapper = mock(UserFollowMapper.class);
        userMapper = mock(UserMapper.class);
        userService = mock(UserService.class);
        blockService = mock(BlockService.class);
        service = new FollowServiceImpl(userFollowMapper, userMapper, userService, blockService,
                mock(ApplicationEventPublisher.class), mock(UserSnapshotCache.class));
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(userService.findCards(any())).thenReturn(Map.of());
        Page<UserFollow> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(userFollowMapper.selectPage(any(), any())).thenReturn(page);
    }

    @ParameterizedTest
    @EnumSource(value = BlockDirection.class, names = {
            "BLOCKED_BY_TARGET", "BLOCKED_BY_ACTOR", "MUTUAL"})
    void followersRejectsAnyBlockDirection(BlockDirection direction) {
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(direction);

        assertThatThrownBy(() -> service.pageFollowers(TARGET, 1, 10, VIEWER))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已限制查看关注列表")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        verify(userFollowMapper, never()).selectPage(any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = BlockDirection.class, names = {
            "BLOCKED_BY_TARGET", "BLOCKED_BY_ACTOR", "MUTUAL"})
    void followingRejectsAnyBlockDirection(BlockDirection direction) {
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(direction);

        assertThatThrownBy(() -> service.pageFollowing(TARGET, 1, 10, VIEWER))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已限制查看关注列表")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        verify(userFollowMapper, never()).selectPage(any(), any());
    }

    @Test
    void existenceWinsBeforeDirectionCheck() {
        when(userMapper.selectById(TARGET)).thenReturn(null);

        assertThatThrownBy(() -> service.pageFollowers(TARGET, 1, 10, VIEWER))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.pageFollowing(TARGET, 1, 10, VIEWER))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        verify(blockService, never()).checkDirection(any(), any());
        verify(userFollowMapper, never()).selectPage(any(), any());
    }

    @Test
    void followersFiltersViewerBlockedRelations() {
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(BlockDirection.NONE);
        when(blockService.listBlockedRelationIds(VIEWER, 1000)).thenReturn(List.of(7L, 8L));

        service.pageFollowers(TARGET, 1, 10, VIEWER);

        LambdaQueryWrapper<UserFollow> wrapper = capturedWrapper();
        assertThat(wrapper.getSqlSegment()).contains("follower_id NOT IN");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(7L, 8L);
    }

    @Test
    void followingFiltersViewerBlockedRelations() {
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(BlockDirection.NONE);
        when(blockService.listBlockedRelationIds(VIEWER, 1000)).thenReturn(List.of(7L, 8L));

        service.pageFollowing(TARGET, 1, 10, VIEWER);

        LambdaQueryWrapper<UserFollow> wrapper = capturedWrapper();
        assertThat(wrapper.getSqlSegment()).contains("followee_id NOT IN");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(7L, 8L);
    }

    @Test
    void selfViewSkipsDirectionButStillFiltersOwnBlockedRelations() {
        when(blockService.listBlockedRelationIds(TARGET, 1000)).thenReturn(List.of(7L));

        service.pageFollowers(TARGET, 1, 10, TARGET);

        verify(blockService, never()).checkDirection(any(), any());
        verify(blockService).listBlockedRelationIds(TARGET, 1000);
        assertThat(capturedWrapper().getSqlSegment()).contains("follower_id NOT IN");
    }

    @Test
    void guestViewDoesNotReadBlockRelations() {
        service.pageFollowers(TARGET, 1, 10, null);

        verify(blockService, never()).checkDirection(any(), any());
        verify(blockService, never()).listBlockedRelationIds(any(), any(Integer.class));
        assertThat(capturedWrapper().getSqlSegment()).doesNotContain("NOT IN");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private LambdaQueryWrapper<UserFollow> capturedWrapper() {
        ArgumentCaptor<LambdaQueryWrapper<UserFollow>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(userFollowMapper).selectPage(any(), captor.capture());
        return captor.getValue();
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        return user;
    }
}
