package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.dto.AdminBadgeGrantRequest;
import com.stellarloft.identity.dto.AdminBadgeSaveRequest;
import com.stellarloft.identity.dto.AdminBadgeUpdateRequest;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.vo.BadgeAdminItem;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 徽章后台端点的透传与权限面（10.2 验收：MODERATOR 调徽章 CRUD / 手颁回收 → 403/10004）。
 *
 * <p>网关 403 由类级 {@code @PreAuthorize("hasRole('ADMIN')")} 保证（反射断言为静态面）；
 * 业务校验在 {@code BadgeServiceImpl}（Mockito 层 + {@code BadgeAdminSqlTest} H2 层）。
 */
class AdminBadgeControllerTest {

    private final BadgeService badgeService = mock(BadgeService.class);
    private final AdminBadgeController controller = new AdminBadgeController(badgeService);
    private final AuthPrincipal admin = new AuthPrincipal(9L, "ADMIN");

    @Test
    void adminOnlyGateIsDeclaredAtClassLevel() {
        PreAuthorize annotation = AdminBadgeController.class.getAnnotation(PreAuthorize.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasRole('ADMIN')");
    }

    @Test
    void listDelegatesToFullAdminCatalog() {
        BadgeAdminItem item = item(1L, "FIRST_POST", 3);
        when(badgeService.listAllForAdmin()).thenReturn(List.of(item));

        ApiResponse<List<BadgeAdminItem>> response = controller.list();

        assertThat(response.data()).containsExactly(item);
    }

    @Test
    void createPassesOperatorAndRequestThrough() {
        AdminBadgeSaveRequest request = new AdminBadgeSaveRequest(
                "STARGAZER", "观星者", "收藏 100 篇帖子", "🔭", 90, true);
        BadgeAdminItem created = item(20L, "STARGAZER", 0);
        when(badgeService.createBadge(9L, request)).thenReturn(created);

        ApiResponse<BadgeAdminItem> response = controller.create(request, admin);

        assertThat(response.data()).isEqualTo(created);
        verify(badgeService).createBadge(9L, request);
    }

    @Test
    void updateAndDeletePassIdsThrough() {
        AdminBadgeUpdateRequest request = new AdminBadgeUpdateRequest(
                "新名字", "说明", "✨", 5, false);
        when(badgeService.updateBadge(9L, 20L, request)).thenReturn(item(20L, "STARGAZER", 0));

        controller.update(20L, request, admin);
        controller.delete(20L, admin);

        verify(badgeService).updateBadge(9L, 20L, request);
        verify(badgeService).deleteBadge(9L, 20L);
    }

    @Test
    void grantReturnsIdempotentGrantedFlag() {
        AdminBadgeGrantRequest request = new AdminBadgeGrantRequest("FIRST_POST", "运营补偿");
        when(badgeService.grantManual(9L, 42L, "FIRST_POST", "运营补偿")).thenReturn(false);

        ApiResponse<Boolean> response = controller.grant(42L, request, admin);

        assertThat(response.data()).isFalse();
    }

    @Test
    void revokePassesOptionalReason() {
        controller.revoke(42L, "FIRST_POST", "误颁回收", admin);
        controller.revoke(42L, "FIRST_POST", null, admin);

        verify(badgeService).revokeManual(eq(9L), eq(42L), eq("FIRST_POST"), eq("误颁回收"));
        verify(badgeService).revokeManual(eq(9L), eq(42L), eq("FIRST_POST"), eq(null));
    }

    @Test
    void allEndpointsArePublicMethodsOnTheAdminContract() throws Exception {
        // 端点清单固化：路由矩阵测试依赖这些方法对应的路径存在
        for (String name : new String[]{"list", "create", "update", "delete", "grant", "revoke"}) {
            Method method = findMethod(name);
            assertThat(method).as(name).isNotNull();
        }
    }

    private static Method findMethod(String name) {
        for (Method method : AdminBadgeController.class.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        return null;
    }

    private static BadgeAdminItem item(long id, String code, int holderCount) {
        return new BadgeAdminItem(id, code, "展示名", "说明", "🏆", 10,
                false, true, holderCount, LocalDateTime.now(), LocalDateTime.now());
    }
}
