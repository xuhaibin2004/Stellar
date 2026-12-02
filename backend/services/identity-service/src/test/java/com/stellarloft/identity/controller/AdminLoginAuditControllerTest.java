package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.service.AdminLoginAuditService;
import com.stellarloft.identity.vo.AdminLoginAuditItem;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminLoginAuditControllerTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 11, 22, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 11, 29, 12, 0);

    private final AdminLoginAuditService service = mock(AdminLoginAuditService.class);
    private final AdminLoginAuditController controller = new AdminLoginAuditController(service);

    @Test
    void passesAdminFiltersThrough() {
        when(service.page(42L, false, "FAILED", "BAD_CREDENTIALS", "203.0.113.7", "138****",
                FROM, TO, 2, 20)).thenReturn(emptyPage());

        ApiResponse<PageResult<AdminLoginAuditItem>> response = controller.list(
                42L, false, "FAILED", "BAD_CREDENTIALS", "203.0.113.7", "138****", FROM, TO, 2, 20);

        assertThat(response.code()).isZero();
        verify(service).page(42L, false, "FAILED", "BAD_CREDENTIALS", "203.0.113.7", "138****", FROM, TO, 2, 20);
    }

    @Test
    void unmatchedOnlyAndDefaultsFlowThrough() {
        when(service.page(null, true, null, null, null, null, null, null, 1, 10)).thenReturn(emptyPage());

        ApiResponse<PageResult<AdminLoginAuditItem>> response = controller.list(
                null, true, null, null, null, null, null, null, 1, 10);

        assertThat(response.code()).isZero();
        verify(service).page(null, true, null, null, null, null, null, null, 1, 10);
    }

    @Test
    void serviceValidationFailureBubblesUp() {
        when(service.page(any(), anyBoolean(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(new BizException(ErrorCode.VALIDATION_FAILED, "userId 与 unmatchedOnly 不能同时传入"));

        assertThatThrownBy(() -> controller.list(42L, true, null, null, null, null, null, null, 1, 10))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    private static PageResult<AdminLoginAuditItem> emptyPage() {
        return new PageResult<>(List.of(), 0, 1, 10);
    }
}
