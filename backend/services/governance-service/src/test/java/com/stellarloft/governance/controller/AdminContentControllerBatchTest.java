package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.exception.GlobalExceptionHandler;
import com.stellarloft.governance.dto.BatchItemOutcome;
import com.stellarloft.governance.dto.BatchModerationRequest;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.TargetKey;
import com.stellarloft.governance.service.ModerationService;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 批量内容处置端点回归：请求校验在进 Service 之前被 400/10001 拦截
 * （standalone MockMvc，不注入 @AuthenticationPrincipal，仅测校验失败路径）；
 * 校验通过时操作人取自 {@code @AuthenticationPrincipal} 并原样委托编排服务；
 * 权限沿用类级 {@code @PreAuthorize}，方法级不得出现覆写（与单条端点同口径）。
 */
class AdminContentControllerBatchTest {

    private final ModerationService moderationService = mock(ModerationService.class);
    private final AdminContentController controller = new AdminContentController(moderationService);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void emptyItemsRejectedByBeanValidationBeforeService() throws Exception {
        mockMvc.perform(post("/api/admin/content/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"HIDE\",\"items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));

        verifyNoInteractions(moderationService);
    }

    @Test
    void overlongReasonRejectedByBeanValidation() throws Exception {
        mockMvc.perform(post("/api/admin/content/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"HIDE\",\"items\":[{\"targetType\":\"POST\",\"targetId\":1}],"
                                + "\"reason\":\"" + "x".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));

        verifyNoInteractions(moderationService);
    }

    @Test
    void nonPositiveTargetIdRejectedByNestedValidation() throws Exception {
        // items 元素上的 @Valid 必须级联生效：TargetKey.targetId=0 应在进 Service 前被拦
        mockMvc.perform(post("/api/admin/content/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"HIDE\",\"items\":[{\"targetType\":\"POST\",\"targetId\":0}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));

        verifyNoInteractions(moderationService);
    }

    @Test
    void batchModerateDelegatesWithOperatorFromPrincipal() {
        BatchModerationRequest request = new BatchModerationRequest("HIDE",
                List.of(new TargetKey("POST", 2L), new TargetKey("COMMENT", 5L)), "违规刷屏", null);
        BatchOperationResponse response = new BatchOperationResponse(2, 2, 0, 0, List.of(
                BatchItemOutcome.resolved("POST", 2L), BatchItemOutcome.resolved("COMMENT", 5L)));
        when(moderationService.batchModerate(9L, request)).thenReturn(response);

        ApiResponse<BatchOperationResponse> result =
                controller.batchModerate(request, new AuthPrincipal(9L, "MODERATOR"));

        verify(moderationService).batchModerate(9L, request);
        assertThat(result.data()).isSameAs(response);
    }

    @Test
    void batchEndpointCoveredByClassLevelPreAuthorize() throws Exception {
        // 网关 / README / 服务层均已预登记该端点，这里锁定权限口径：类级 MODERATOR+ADMIN，方法级不得覆写
        assertThat(AdminContentController.class.getAnnotation(PreAuthorize.class))
                .as("类级 @PreAuthorize 必须存在")
                .isNotNull()
                .satisfies(a -> assertThat(a.value()).isEqualTo("hasAnyRole('MODERATOR','ADMIN')"));
        assertThat(AdminContentController.class
                .getMethod("batchModerate", BatchModerationRequest.class, AuthPrincipal.class)
                .getAnnotation(PreAuthorize.class)).as("方法级不得覆写类级权限").isNull();
    }
}
