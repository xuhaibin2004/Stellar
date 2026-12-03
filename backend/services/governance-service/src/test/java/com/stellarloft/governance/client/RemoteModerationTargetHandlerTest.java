package com.stellarloft.governance.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetSnapshot;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetOwnership;
import com.stellarloft.moderation.api.ReportTargetType;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RemoteModerationTargetHandlerTest {

    private final ModerationTargetFeignContract api = mock(ModerationTargetFeignContract.class);
    private final RemoteModerationTargetHandler handler =
            new RemoteModerationTargetHandler(ReportTargetType.POST, api, new ObjectMapper(), "内容服务");

    @Test
    void returnsSnapshotOnRemoteSuccess() {
        TargetSnapshot expected = new TargetSnapshot(10L, "标题", null);
        when(api.snapshot(ReportTargetType.POST, 99L, 1L)).thenReturn(ApiResponse.ok(expected));

        assertThat(handler.snapshot(99L, 1L)).isEqualTo(expected);
    }

    @Test
    void propagatesRemoteBizExceptionOnHttpError() {
        when(api.snapshot(ReportTargetType.POST, 99L, 1L))
                .thenThrow(feignError(404, "{\"code\":20004,\"message\":\"帖子不存在\"}"));

        assertThatThrownBy(() -> handler.snapshot(99L, 1L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void failsClosedWhenDownstreamUnavailable() {
        when(api.countPendingReview(ReportTargetType.POST))
                .thenThrow(new FeignException(-1, "connect refused", request(), null, Map.of()) {});

        assertThatThrownBy(handler::countPendingReview)
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void adminRefsDelegatesToBatchEndpoint() {
        AdminTargetRef ref = new AdminTargetRef(1L, 300L, "标题", "PUBLISHED", false, false, false, null);
        when(api.adminRefs(ReportTargetType.POST, List.of(1L, 2L))).thenReturn(ApiResponse.ok(Map.of(1L, ref)));

        Map<Long, AdminTargetRef> refs = handler.adminRefs(List.of(1L, 2L));

        assertThat(refs).containsOnlyKeys(1L).containsValue(ref);
    }

    @Test
    void adminRefsTranslatesRemoteNotFound() {
        when(api.adminRefs(ReportTargetType.POST, List.of(1L)))
                .thenThrow(feignError(404, "{\"code\":20004,\"message\":\"帖子不存在\"}"));

        assertThatThrownBy(() -> handler.adminRefs(List.of(1L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void adminRefsFailsClosedWhenDownstreamUnavailable() {
        when(api.adminRefs(ReportTargetType.POST, List.of(1L)))
                .thenThrow(new FeignException(-1, "connect refused", request(), null, Map.of()) {});

        assertThatThrownBy(() -> handler.adminRefs(List.of(1L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    // ===== 申诉恢复发布（R2 P0 缺口回归守卫） =====

    /**
     * 漏覆写 {@code approveRejected} 时会命中 {@code ModerationTargetHandler} 的默认实现抛
     * {@code 10001 该目标类型不支持此操作}——本用例直接调用真实代理类，不 mock 掉覆写层，
     * 因此「删掉 @Override 方法」这类回归会立刻失败。
     */
    @Test
    void approveRejectedDelegatesToAppealApproveEndpoint() {
        AdminTargetRef restored = new AdminTargetRef(99L, 300L, "标题", "PUBLISHED", false, false, false, null);
        when(api.appealApprove(ReportTargetType.POST, 99L)).thenReturn(ApiResponse.ok(restored));

        assertThat(handler.approveRejected(99L)).isEqualTo(restored);
        verify(api).appealApprove(ReportTargetType.POST, 99L);
    }

    @Test
    void approveRejectedTranslatesRemoteStateConflict() {
        when(api.appealApprove(ReportTargetType.POST, 99L))
                .thenThrow(feignError(409, "{\"code\":20005,\"message\":\"当前状态不支持该操作\"}"));

        assertThatThrownBy(() -> handler.approveRejected(99L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    /** 路径写错时远端会 404/405，但只有真跑才暴露；这里用反射钉死契约路径 */
    @Test
    void appealApproveContractPointsToAppealApprovePath() throws NoSuchMethodException {
        Method method = ModerationTargetFeignContract.class.getMethod("appealApprove", String.class, Long.class);
        PostMapping mapping = method.getAnnotation(PostMapping.class);

        assertThat(mapping).as("appealApprove 必须声明为 POST").isNotNull();
        assertThat(mapping.value()).containsExactly("/{targetType}/{targetId}/appeal-approve");
    }

    /**
     * 含软删归属（CONTENT_DELETE 申诉的归属强校验）：必须覆写代理。
     * 删掉 {@code @Override} 会落到接口默认实现抛 10001 —— 编译能过、mock 单测也过，只有真跑才炸。
     */
    @Test
    void ownershipDelegatesToOwnershipEndpoint() {
        TargetOwnership ownership = new TargetOwnership(99L, 300L, true);
        when(api.ownership(ReportTargetType.POST, 99L)).thenReturn(ApiResponse.ok(ownership));

        assertThat(handler.ownership(99L)).isEqualTo(ownership);
        verify(api).ownership(ReportTargetType.POST, 99L);
    }

    @Test
    void ownershipTranslatesRemoteNotFound() {
        when(api.ownership(ReportTargetType.POST, 404L))
                .thenThrow(feignError(404, "{\"code\":20004,\"message\":\"目标不存在\"}"));

        assertThatThrownBy(() -> handler.ownership(404L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void ownershipContractPointsToOwnershipPath() throws NoSuchMethodException {
        Method method = ModerationTargetFeignContract.class.getMethod("ownership", String.class, Long.class);
        GetMapping mapping = method.getAnnotation(GetMapping.class);

        assertThat(mapping).as("ownership 必须声明为 GET").isNotNull();
        assertThat(mapping.value()).containsExactly("/{targetType}/{targetId}/ownership");
    }

    private static FeignException feignError(int status, String body) {
        return new FeignException(status, "remote error", request(),
                body.getBytes(StandardCharsets.UTF_8), Map.of()) {};
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.GET, "http://stellar-content/internal/moderation/targets",
                Map.of(), null, new RequestTemplate());
    }
}
