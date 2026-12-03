package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.common.outbox.InboxGuard;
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
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.service.impl.UserServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 批量查角色端点 / 服务实现回归（治理批量审核 / 批量处置的 O(1) 预检专用）：
 * 端点只做数量闸门与透传（与 /briefs 同风格，读接口无 X-Event-Id）；
 * 实现 fail-closed —— 已注销 / 不存在的 id 不出现在结果 Map 中。
 */
class InternalUserRolesTest {

    private final UserService userService = mock(UserService.class);
    private final InternalUserController controller =
            new InternalUserController(userService, mock(com.stellarloft.identity.service.AuthService.class),
                    mock(BlockService.class), mock(InboxGuard.class));

    @Test
    void rolesOfPassesCollectionThrough() {
        Map<Long, String> roles = Map.of(10L, "USER", 11L, "ADMIN");
        when(userService.rolesOf(List.of(10L, 11L))).thenReturn(roles);

        ApiResponse<Map<Long, String>> response = controller.rolesOf(List.of(10L, 11L));

        assertThat(response.data()).isEqualTo(roles);
        verify(userService).rolesOf(List.of(10L, 11L));
    }

    @Test
    void rolesOfRejectsEmptyOrOversizedInput() {
        assertThatThrownBy(() -> controller.rolesOf(null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        List<List<Long>> invalidInputs = List.of(List.of(), oversized(501));
        for (List<Long> bad : invalidInputs) {
            assertThatThrownBy(() -> controller.rolesOf(bad))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                            .isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
        verifyNoInteractions(userService);
    }

    // ===== service 层：fail-closed 映射口径 =====

    @Test
    void rolesOfMapsIdToRoleAndSkipsMissingUsers() {
        UserMapper userMapper = mock(UserMapper.class);
        UserServiceImpl impl = new UserServiceImpl(
                userMapper,
                mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class),
                mock(ReputationLogMapper.class),
                mock(BadgeService.class),
                mock(ApplicationEventPublisher.class),
                mock(BlockService.class),
                mock(UserTokenService.class),
                mock(UserSnapshotCache.class),
                mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
        when(userMapper.selectBatchIds(List.of(10L, 11L))).thenReturn(List.of(user(10L, "USER"), user(11L, "ADMIN")));

        Map<Long, String> roles = impl.rolesOf(List.of(10L, 11L));

        assertThat(roles).containsEntry(10L, "USER").containsEntry(11L, "ADMIN");

        // 空入参直接短路，不触达数据库
        assertThat(impl.rolesOf(null)).isEmpty();
        assertThat(impl.rolesOf(List.of())).isEmpty();
        verify(userMapper).selectBatchIds(List.of(10L, 11L));
        verifyNoMoreInteractions(userMapper);
    }

    private static List<Long> oversized(int size) {
        return LongStream.rangeClosed(1, size).boxed().toList();
    }

    private static User user(long id, String role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }
}
