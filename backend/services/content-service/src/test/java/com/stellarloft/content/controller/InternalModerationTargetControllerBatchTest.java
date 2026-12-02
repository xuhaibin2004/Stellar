package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批量后台引用端点回归（治理批量审核 / 批量处置的 O(1) 批量预检）：
 * 按 targetType 分派给对应 handler、数量闸门在分派之前（非法批量不触达 handler）、
 * 未知目标类型沿用 {@code ModerationTargetDispatcher} 的 10001 语义。
 */
class InternalModerationTargetControllerBatchTest {

    private final ModerationTargetHandler handler = mock(ModerationTargetHandler.class);

    /** dispatcher 的 {@code Map.copyOf} 拒绝 null key，而未打桩的 targetType() 恰恰返回 null：先打桩再构造 */
    private InternalModerationTargetController controller() {
        when(handler.targetType()).thenReturn("POST");
        return new InternalModerationTargetController(List.of(handler));
    }

    @Test
    void adminRefsDelegatesToHandlerByType() {
        InternalModerationTargetController controller = controller();
        Map<Long, AdminTargetRef> refs = Map.of(1L, ref(1L), 2L, ref(2L));
        when(handler.adminRefs(List.of(1L, 2L))).thenReturn(refs);

        ApiResponse<Map<Long, AdminTargetRef>> response = controller.adminRefs("POST", List.of(1L, 2L));

        assertThat(response.data()).isEqualTo(refs);
        verify(handler).adminRefs(List.of(1L, 2L));
    }

    @Test
    void adminRefsRejectsEmptyOrOversizedBatches() {
        InternalModerationTargetController controller = controller();
        assertThatThrownBy(() -> controller.adminRefs("POST", null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        List<List<Long>> invalidInputs = List.of(List.of(), oversized(201));
        for (List<Long> bad : invalidInputs) {
            assertThatThrownBy(() -> controller.adminRefs("POST", bad))
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                            .isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
        verify(handler, never()).adminRefs(any());
    }

    @Test
    void adminRefsRejectsUnknownTargetType() {
        InternalModerationTargetController controller = controller();
        // registry 只注册了 POST；未知类型在分派层即拒绝（10001），不触达 handler
        assertThatThrownBy(() -> controller.adminRefs("BOARD", List.of(1L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(handler, never()).adminRefs(any());
    }

    private static List<Long> oversized(int size) {
        return LongStream.rangeClosed(1, size).boxed().toList();
    }

    private static AdminTargetRef ref(long id) {
        return new AdminTargetRef(id, 10L, "标题", "PUBLISHED", false, false, false, null);
    }
}
