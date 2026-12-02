package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.dto.UpdateMeRequest;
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
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 改资料入口的敏感词防线（阶段四）：昵称 / 简介 / 技术栈标签，任一命中即整单拒绝。
 *
 * <p><b>「命中即拒」与「拒在写库之前」是两件事，本类两条都钉</b>：如果校验排在
 * {@code requireUser} 之后，被拒的请求已经打了一次数据库；如果排在
 * {@code userTechTagMapper.delete} 之后，标签已经被删掉了才抛异常——虽然事务会回滚，
 * 但那是在用户已经付出一次数据库写代价之后。
 *
 * <p><b>哨兵</b>：{@code userMapper.selectById} 返回 {@code null}，于是 {@code requireUser}
 * 抛 {@code 404「用户不存在」}。看到 404 = 守卫已放行（走到了取行那一步）；
 * 看到 {@code 400/10001} = 守卫拦下了。
 */
class UserServiceImplSensitiveWordTest {

    private static final long USER_ID = 7L;

    private UserMapper userMapper;
    private UserTechTagMapper userTechTagMapper;
    private SensitiveWordMatcher matcher;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        userTechTagMapper = mock(UserTechTagMapper.class);
        // 哨兵：守卫放行后第一件事就是取行，取不到即 404
        when(userMapper.selectById(USER_ID)).thenReturn(null);

        matcher = new SensitiveWordMatcher("");
        service = new UserServiceImpl(
                userMapper,
                userTechTagMapper,
                mock(UserFollowMapper.class),
                mock(ReputationLogMapper.class),
                mock(BadgeService.class),
                mock(ApplicationEventPublisher.class),
                mock(BlockService.class),
                mock(UserTokenService.class),
                mock(UserSnapshotCache.class),
                mock(UserPunishmentExpiryService.class),
                new SensitiveContentGuard(matcher, true));
    }

    @Test
    void sensitiveNicknameIsRejectedBeforeAnyDatabaseAccess() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);

        assertRejected(new UpdateMeRequest("违禁词昵称", null, List.of()));

        // 一次数据库往返都不该发生：取行、改行、删标签全部 never
        verify(userMapper, never()).selectById(anyLong());
        verify(userMapper, never()).updateById(any(User.class));
        verify(userTechTagMapper, never()).delete(any());
    }

    @Test
    void sensitiveBioIsRejectedBeforeAnyDatabaseAccess() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);

        assertRejected(new UpdateMeRequest("星野", "我的简介里有违禁词", List.of()));

        verify(userMapper, never()).selectById(anyLong());
        verify(userTechTagMapper, never()).delete(any());
    }

    @Test
    void sensitiveTechTagIsRejectedBeforeAnyDatabaseAccess() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);

        assertRejected(new UpdateMeRequest("星野", "Java / 后端", List.of("Java", "违禁词")));

        // 标签是最容易被漏掉的一个字段：昵称和简介都干净，只有第 2 个标签命中
        verify(userMapper, never()).selectById(anyLong());
        verify(userTechTagMapper, never()).delete(any());
    }

    @Test
    void removingTheWordLetsTheUpdateReachTheDatabase() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);
        assertRejected(new UpdateMeRequest("违禁词昵称", null, List.of()));

        assertThat(matcher.updateDynamicRules(List.of(), 2L)).isTrue();

        // 守卫已放行 → 撞上哨兵 404，证明后面那条真实路径确实被走到了
        assertThatThrownBy(() -> service.updateMyProfile(USER_ID,
                new UpdateMeRequest("违禁词昵称", null, List.of())))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(userMapper).selectById(USER_ID);
    }

    private void assertRejected(UpdateMeRequest request) {
        assertThatThrownBy(() -> service.updateMyProfile(USER_ID, request))
                .isInstanceOf(BizException.class)
                .hasMessage(SensitiveContentGuard.REJECT_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
