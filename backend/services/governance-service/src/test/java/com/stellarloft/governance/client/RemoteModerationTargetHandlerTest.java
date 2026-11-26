package com.stellarloft.governance.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetSnapshot;
import com.stellarloft.moderation.api.ReportTargetType;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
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

    private static FeignException feignError(int status, String body) {
        return new FeignException(status, "remote error", request(),
                body.getBytes(StandardCharsets.UTF_8), Map.of()) {};
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.GET, "http://stellar-content/internal/moderation/targets",
                Map.of(), null, new RequestTemplate());
    }
}
