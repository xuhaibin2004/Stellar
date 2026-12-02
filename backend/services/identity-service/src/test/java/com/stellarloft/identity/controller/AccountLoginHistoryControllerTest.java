package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.service.AccountLoginHistoryService;
import com.stellarloft.identity.vo.LoginHistoryResponse;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountLoginHistoryControllerTest {

    private final AccountLoginHistoryService service = mock(AccountLoginHistoryService.class);
    private final AccountLoginHistoryController controller = new AccountLoginHistoryController(service);
    private final AuthPrincipal principal = new AuthPrincipal(7L, "USER");

    @Test
    void passesCurrentUserIdAndParamsThrough() {
        when(service.list(7L, 2, 20, "FAILED", 7))
                .thenReturn(new LoginHistoryResponse(List.of(), 0, 2, 20, 30));

        ApiResponse<LoginHistoryResponse> response = controller.list(principal, 2, 20, "FAILED", 7);

        assertThat(response.code()).isZero();
        assertThat(response.data().page()).isEqualTo(2);
        assertThat(response.data().retentionDays()).isEqualTo(30);
        // 隔离键只来自登录态 principal，绝不来自请求参数
        verify(service).list(7L, 2, 20, "FAILED", 7);
    }

    @Test
    void defaultPagingAndMissingOptionalsFlowThrough() {
        when(service.list(7L, 1, 10, null, null))
                .thenReturn(new LoginHistoryResponse(List.of(), 0, 1, 10, 30));

        ApiResponse<LoginHistoryResponse> response = controller.list(principal, 1, 10, null, null);

        assertThat(response.code()).isZero();
        verify(service).list(7L, 1, 10, null, null);
    }

    @Test
    void serviceValidationFailureBubblesUp() {
        when(service.list(eq(7L), anyInt(), anyInt(), eq("HACK"), any()))
                .thenThrow(new BizException(ErrorCode.VALIDATION_FAILED, "result 筛选值不合法"));

        assertThatThrownBy(() -> controller.list(principal, 1, 10, "HACK", 30))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
