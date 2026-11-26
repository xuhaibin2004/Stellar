package com.stellarloft.notification.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.BlockPair;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BlockFeignFacadeTest {

    private final BlockFeignApi api = mock(BlockFeignApi.class);
    private final BlockFeignFacade facade = new BlockFeignFacade(api, new ObjectMapper());

    @Test
    void shortCircuitsNullUserIdsWithoutRpc() {
        assertThat(facade.isBlocked(null, 2L)).isFalse();
        assertThat(facade.isBlocked(1L, null)).isFalse();

        verifyNoInteractions(api);
    }

    @Test
    void returnsRemoteBooleanResult() {
        when(api.isBlocked(1L, 2L)).thenReturn(ApiResponse.ok(true));

        assertThat(facade.isBlocked(1L, 2L)).isTrue();
    }

    @Test
    void failsClosedWhenIdentityUnavailable() {
        when(api.isBlocked(1L, 2L))
                .thenThrow(new FeignException(-1, "connect refused", request(), null, Map.of()) {});

        assertThatThrownBy(() -> facade.isBlocked(1L, 2L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void returnsOnlyBlockedPairsFromBatch() {
        BlockPair blocked = new BlockPair(1L, 2L);
        BlockPair allowed = new BlockPair(1L, 3L);
        when(api.findBlockedPairs(Set.of(blocked, allowed))).thenReturn(ApiResponse.ok(Set.of(blocked)));

        assertThat(facade.findBlockedPairs(List.of(blocked, allowed))).containsExactly(blocked);
    }

    @Test
    void batchFailureFailsClosed() {
        BlockPair pair = new BlockPair(1L, 2L);
        when(api.findBlockedPairs(Set.of(pair)))
                .thenThrow(new FeignException(-1, "connect refused", request(), null, Map.of()) {});

        assertThatThrownBy(() -> facade.findBlockedPairs(List.of(pair)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void batchRejectsNullDataAndFiltersInvalidPairs() {
        BlockPair pair = new BlockPair(1L, 2L);
        when(api.findBlockedPairs(Set.of(pair))).thenReturn(ApiResponse.ok(null));

        assertThatThrownBy(() -> facade.findBlockedPairs(List.of(pair, new BlockPair(null, 2L))))
                .isInstanceOf(BizException.class);
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.GET, "http://stellar-identity/internal/users/blocks/check",
                Map.of(), null, new RequestTemplate());
    }
}
