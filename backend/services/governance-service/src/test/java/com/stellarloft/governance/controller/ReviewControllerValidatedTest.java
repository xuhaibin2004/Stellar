package com.stellarloft.governance.controller;

import com.stellarloft.common.exception.GlobalExceptionHandler;
import com.stellarloft.governance.service.ReviewService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审核接口 Bean Validation 回归（standalone MockMvc，不注入 @AuthenticationPrincipal，仅测校验失败路径）：
 * 单条驳回备注超长 / 批量超过 50 项 / TargetKey 缺 targetId 都应在进 Service 之前被 400/10001 拦截，
 * 校验失败路径不触达编排服务。
 */
class ReviewControllerValidatedTest {

    private final ReviewService reviewService = mock(ReviewService.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ReviewController(reviewService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void rejectWithOverlongNoteIsRejectedByBeanValidation() throws Exception {
        mockMvc.perform(post("/api/admin/reviews/posts/1/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"" + "x".repeat(300) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    void batchWithFiftyOneItemsIsRejectedByBeanValidation() throws Exception {
        StringBuilder items = new StringBuilder();
        for (int i = 1; i <= 51; i++) {
            if (i > 1) {
                items.append(',');
            }
            items.append("{\"targetType\":\"POST\",\"targetId\":").append(i).append('}');
        }
        mockMvc.perform(post("/api/admin/reviews/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\",\"items\":[" + items + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    void batchTargetKeyWithNullIdRejected() throws Exception {
        mockMvc.perform(post("/api/admin/reviews/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\",\"items\":[{\"targetType\":\"POST\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }
}
