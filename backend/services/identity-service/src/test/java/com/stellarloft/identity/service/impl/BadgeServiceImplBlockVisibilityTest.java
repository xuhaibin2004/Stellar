package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.map.BadgeMapper;
import com.stellarloft.identity.map.UserBadgeMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.moderation.api.AuditRecorder;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BadgeServiceImplBlockVisibilityTest {

    private static final long VIEWER = 10L;
    private static final long TARGET = 20L;

    @BeforeAll
    static void initEntityMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, Badge.class);
        TableInfoHelper.initTableInfo(assistant, UserBadge.class);
    }

    private BadgeMapper badgeMapper;
    private UserBadgeMapper userBadgeMapper;
    private UserMapper userMapper;
    private BlockService blockService;
    private BadgeServiceImpl service;

    @BeforeEach
    void setUp() {
        badgeMapper = mock(BadgeMapper.class);
        userBadgeMapper = mock(UserBadgeMapper.class);
        userMapper = mock(UserMapper.class);
        blockService = mock(BlockService.class);
        service = new BadgeServiceImpl(badgeMapper, userBadgeMapper, userMapper, blockService,
                mock(ApplicationEventPublisher.class), mock(TransactionTemplate.class),
                mock(AuditRecorder.class));
    }

    @Test
    void existenceWinsBeforeDirectionCheck() {
        when(userMapper.selectById(TARGET)).thenReturn(null);

        assertThatThrownBy(() -> service.listWithOwnership(TARGET, VIEWER))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        verifyNoInteractions(blockService);
        verifyNoInteractions(badgeMapper);
        verifyNoInteractions(userBadgeMapper);
    }

    @ParameterizedTest
    @EnumSource(value = BlockDirection.class, names = {
            "BLOCKED_BY_TARGET", "BLOCKED_BY_ACTOR", "MUTUAL"})
    void rejectsAnyBlockDirection(BlockDirection direction) {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(direction);

        assertThatThrownBy(() -> service.listWithOwnership(TARGET, VIEWER))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已限制查看徽章墙")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));

        verify(badgeMapper, never()).selectList(any());
        verify(userBadgeMapper, never()).selectList(any());
    }

    @Test
    void guestAndSelfBypassDirectionCheck() {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(badgeMapper.selectList(any())).thenReturn(List.of());
        when(userBadgeMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.listWithOwnership(TARGET, null)).isEmpty();
        assertThat(service.listWithOwnership(TARGET, TARGET)).isEmpty();

        verify(blockService, never()).checkDirection(any(), any());
    }

    @Test
    void noBlockKeepsNormalBadgeWallRead() {
        when(userMapper.selectById(TARGET)).thenReturn(user(TARGET));
        when(blockService.checkDirection(VIEWER, TARGET)).thenReturn(BlockDirection.NONE);
        when(badgeMapper.selectList(any())).thenReturn(List.of());
        when(userBadgeMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.listWithOwnership(TARGET, VIEWER)).isEmpty();

        verify(blockService).checkDirection(VIEWER, TARGET);
        verify(badgeMapper).selectList(any());
        verify(userBadgeMapper).selectList(any());
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        return user;
    }
}
