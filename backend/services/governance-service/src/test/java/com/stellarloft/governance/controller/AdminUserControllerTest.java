package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.dto.AdminReputationAdjustRequest;
import com.stellarloft.governance.dto.AdminRoleUpdateRequest;
import com.stellarloft.governance.dto.AdminUserDisableRequest;
import com.stellarloft.governance.dto.PunishRequest;
import com.stellarloft.governance.service.PunishmentService;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台用户控制器回归：DISABLED 状态放行、角色 / 启停 / 调分四个动作仅 ADMIN
 * （方法级 {@code @PreAuthorize} 覆写类级 MODERATOR+ADMIN）、参数原样透传编排服务。
 */
class AdminUserControllerTest {

    private final UserFacade userService = mock(UserFacade.class);
    private final PunishmentService punishmentService = mock(PunishmentService.class);
    private final AdminUserController controller = new AdminUserController(userService, punishmentService);

    @Test
    void listPassesDisabledStatusThrough() {
        when(userService.adminPage(null, "DISABLED", 1, 10))
                .thenReturn(new PageResult<AdminUserItem>(List.of(), 0, 1, 10));

        ApiResponse<PageResult<AdminUserItem>> response = controller.list(null, "DISABLED", 1, 10);

        verify(userService).adminPage(null, "DISABLED", 1, 10);
        assertThat(response.data()).isNotNull();
        assertThat(response.data().page()).isEqualTo(1);
    }

    @Test
    void listRejectsUnknownStatus() {
        assertThatThrownBy(() -> controller.list(null, "SUSPENDED", 1, 10))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("DISABLED")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void newAdminEndpointsAreAdminOnlyByMethodAnnotation() throws Exception {
        for (String name : new String[]{"changeRole", "disable", "enable", "adjustReputation"}) {
            Method method = adminMethod(name);
            PreAuthorize annotation = method.getAnnotation(PreAuthorize.class);
            assertThat(annotation).as("方法 %s 必须有方法级 @PreAuthorize", name).isNotNull();
            assertThat(annotation.value()).isEqualTo("hasRole('ADMIN')");
        }
        // list / ban 保持类级 MODERATOR+ADMIN：不得出现方法级覆写
        assertThat(AdminUserController.class.getMethod("list", String.class, String.class, int.class, int.class)
                .getAnnotation(PreAuthorize.class)).isNull();
        assertThat(AdminUserController.class
                .getMethod("ban", Long.class, PunishRequest.class, AuthPrincipal.class)
                .getAnnotation(PreAuthorize.class)).isNull();
    }

    @Test
    void changeRoleDelegatesToPunishmentService() {
        AdminUserItem item = new AdminUserItem(7L, "u7", "昵称7", "MODERATOR", "ACTIVE",
                null, null, null, 0, 0, 0, LocalDateTime.now());
        when(punishmentService.changeRole(9L, 7L, "MODERATOR", "reason")).thenReturn(item);

        ApiResponse<AdminUserItem> response = controller.changeRole(7L,
                new AdminRoleUpdateRequest("MODERATOR", "reason"), new AuthPrincipal(9L, "ADMIN"));

        verify(punishmentService).changeRole(9L, 7L, "MODERATOR", "reason");
        assertThat(response.data()).isSameAs(item);
    }

    @Test
    void adjustReputationDelegatesWithDeltaAndReason() {
        AdminReputationAdjustResponse result = new AdminReputationAdjustResponse(7L, 10, -50, -10, 0,
                ReputationLevel.L1);
        when(punishmentService.adjustReputation(9L, 7L, -50, "刷分处罚")).thenReturn(result);

        ApiResponse<AdminReputationAdjustResponse> response = controller.adjustReputation(7L,
                new AdminReputationAdjustRequest(-50, "刷分处罚"), new AuthPrincipal(9L, "ADMIN"));

        verify(punishmentService).adjustReputation(9L, 7L, -50, "刷分处罚");
        assertThat(response.data()).isSameAs(result);
    }

    /** 反射取方法：编译未保留参数名也稳定（启用是无请求体的双参方法） */
    private static Method adminMethod(String name) throws Exception {
        return switch (name) {
            case "changeRole" -> AdminUserController.class.getMethod("changeRole",
                    Long.class, AdminRoleUpdateRequest.class, AuthPrincipal.class);
            case "disable" -> AdminUserController.class.getMethod("disable",
                    Long.class, AdminUserDisableRequest.class, AuthPrincipal.class);
            case "enable" -> AdminUserController.class.getMethod("enable", Long.class, AuthPrincipal.class);
            case "adjustReputation" -> AdminUserController.class.getMethod("adjustReputation",
                    Long.class, AdminReputationAdjustRequest.class, AuthPrincipal.class);
            default -> throw new IllegalArgumentException(name);
        };
    }
}
