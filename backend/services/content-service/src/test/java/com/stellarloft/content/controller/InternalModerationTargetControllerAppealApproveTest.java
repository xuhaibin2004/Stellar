package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetOwnership;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 申诉系统 Phase 2 新增内部端点：{@code POST /internal/moderation/targets/{targetType}/{targetId}/appeal-approve}。
 * 按 targetType 分派到对应 Handler 的 {@code approveRejected}。
 */
class InternalModerationTargetControllerAppealApproveTest {

    private final ModerationTargetHandler handler = mock(ModerationTargetHandler.class);

    private InternalModerationTargetController controller() {
        when(handler.targetType()).thenReturn("POST");
        return new InternalModerationTargetController(List.of(handler));
    }

    @Test
    void appealApproveDelegatesToHandlerApproveRejectedByType() {
        InternalModerationTargetController controller = controller();
        AdminTargetRef ref = new AdminTargetRef(1L, 10L, "标题", "PUBLISHED", false, false, false, null);
        when(handler.approveRejected(1L)).thenReturn(ref);

        ApiResponse<AdminTargetRef> response = controller.appealApprove("POST", 1L);

        assertThat(response.data()).isEqualTo(ref);
        verify(handler).approveRejected(1L);
    }

    @Test
    void ownershipDelegatesToHandlerAndReturnsAuthor() {
        InternalModerationTargetController controller = controller();
        TargetOwnership ownership = new TargetOwnership(1L, 10L, true);
        when(handler.ownership(1L)).thenReturn(ownership);

        ApiResponse<TargetOwnership> response = controller.ownership("POST", 1L);

        assertThat(response.data()).isEqualTo(ownership);
        verify(handler).ownership(1L);
    }

    @Test
    void ownershipOnPhysicallyMissingTargetIsNotFound() {
        InternalModerationTargetController controller = controller();
        when(handler.ownership(404L)).thenReturn(null);

        assertThatThrownBy(() -> controller.ownership("POST", 404L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}
