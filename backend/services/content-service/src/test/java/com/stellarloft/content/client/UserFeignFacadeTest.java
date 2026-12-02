package com.stellarloft.content.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import feign.FeignException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link UserFeignFacade} 的失败策略测试：守卫类 fail-closed、读取类 fail-open、计数写入 fire-and-forget。
 */
class UserFeignFacadeTest {

    private final UserFeignApi api = mock(UserFeignApi.class);
    private final UserFeignFacade facade = new UserFeignFacade(api, new ObjectMapper());

    @Test
    void requireActiveUserPropagatesBusinessErrorFromRemote() {
        when(api.requireActiveUser(7L)).thenThrow(feignError(404, "{\"code\":20004,\"message\":\"用户不存在\"}"));

        assertThatThrownBy(() -> facade.requireActiveUser(7L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void requireActiveUserFailsClosedWhenIdentityServiceIsDown() {
        when(api.requireActiveUser(7L)).thenThrow(transportError());

        assertThatThrownBy(() -> facade.requireActiveUser(7L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
                    assertThat(e.getMessage()).contains("身份服务不可用");
                });
    }

    @Test
    void readFallsBackToEmptyMapWhenRemoteFails() {
        when(api.findBriefs(any())).thenThrow(new RuntimeException("boom"));

        assertThat(facade.findBriefs(List.of(1L, 2L))).isEmpty();
    }

    @Test
    void readFallsBackToDefaultLevelWhenRemoteFails() {
        when(api.levelOf(anyLong())).thenThrow(new RuntimeException("boom"));

        assertThat(facade.levelOf(7L)).isEqualTo(ReputationLevel.of(0));
    }

    @Test
    void emptyInputShortCircuitsWithoutCallingRemote() {
        assertThat(facade.findBriefs(List.of())).isEmpty();
        assertThat(facade.findActiveUserIdsByUsernames(List.of())).isEmpty();

        verifyNoInteractions(api);
    }

    @Test
    void readReturnsRemotePayloadOnSuccess() {
        UserBrief brief = new UserBrief(7L, "alice", "Alice", null, "USER");
        when(api.findBriefs(any())).thenReturn(ApiResponse.ok(Map.of(7L, brief)));

        assertThat(facade.findBriefs(List.of(7L))).containsEntry(7L, brief);
    }

    @Test
    void mentionLookupsUseSingleBatchCallsAndReturnRemotePayloads() {
        List<String> usernames = List.of("alice", "bob");
        List<BlockPair> pairs = List.of(new BlockPair(20L, 10L), new BlockPair(30L, 10L));
        BlockPair blocked = pairs.get(0);
        when(api.findActiveUserIdsByUsernames(usernames)).thenReturn(ApiResponse.ok(Map.of("alice", 20L, "bob", 30L)));
        when(api.findBlockedPairs(pairs)).thenReturn(ApiResponse.ok(Set.of(blocked)));

        assertThat(facade.findActiveUserIdsByUsernames(usernames)).containsExactlyInAnyOrderEntriesOf(
                Map.of("alice", 20L, "bob", 30L));
        assertThat(facade.findBlockedPairs(pairs)).containsExactly(blocked);
        verify(api).findActiveUserIdsByUsernames(usernames);
        verify(api).findBlockedPairs(pairs);
    }

    @Test
    void mentionLookupsFailOpenOnTransportErrors() {
        when(api.findActiveUserIdsByUsernames(any())).thenThrow(transportError());
        when(api.findBlockedPairs(any())).thenThrow(transportError());

        assertThat(facade.findActiveUserIdsByUsernames(List.of("alice"))).isEmpty();
        assertThat(facade.findBlockedPairs(List.of(new BlockPair(20L, 10L)))).isEmpty();
    }

    @Test
    void nullRemotePayloadUsesReadFallbackInsteadOfReturningNull() {
        when(api.findBriefs(any())).thenReturn(ApiResponse.ok(null));
        when(api.findActiveUserIdsByUsernames(any())).thenReturn(ApiResponse.ok(null));
        when(api.findBlockedPairs(any())).thenReturn(ApiResponse.ok(null));

        assertThat(facade.findBriefs(List.of(1L))).isEmpty();
        assertThat(facade.findActiveUserIdsByUsernames(List.of("alice"))).isEmpty();
        assertThat(facade.findBlockedPairs(List.of(new BlockPair(20L, 10L)))).isEmpty();
    }

    @Test
    void counterWriteSwallowsRemoteFailure() {
        when(api.adjustPostCount(anyLong(), any(Integer.class))).thenThrow(new RuntimeException("boom"));

        assertThatCode(() -> facade.adjustPostCount(7L, 1)).doesNotThrowAnyException();
    }

    // ===== checkBlockedPairs：写守卫必须 fail-closed =====

    @Test
    void checkBlockedPairsFailsClosedOnTransportError() {
        // 写路径放行等于让拉黑当场失效，必须抛 50000
        when(api.findBlockedPairs(any())).thenThrow(transportError());

        assertThatThrownBy(() -> facade.checkBlockedPairs(List.of(new BlockPair(20L, 10L))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
                    assertThat(e.getMessage()).contains("身份服务不可用");
                });
    }

    @Test
    void checkBlockedPairsFailsClosedOnRemoteBusinessError() {
        when(api.findBlockedPairs(any())).thenThrow(feignError(500, "{\"code\":50000,\"message\":\"boom\"}"));

        assertThatThrownBy(() -> facade.checkBlockedPairs(List.of(new BlockPair(20L, 10L))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void checkBlockedPairsTreatsNullPayloadAsFailureNotAsNoBlock() {
        // 空响应不能当成「无拉黑关系」——那等于把守卫静默关掉
        when(api.findBlockedPairs(any())).thenReturn(ApiResponse.ok(null));

        assertThatThrownBy(() -> facade.checkBlockedPairs(List.of(new BlockPair(20L, 10L))))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("空拉黑结果");
    }

    @Test
    void checkBlockedPairsSkipsRpcForEmptyOrFullyNullInput() {
        assertThat(facade.checkBlockedPairs(List.of())).isEmpty();
        assertThat(facade.checkBlockedPairs(null)).isEmpty();
        assertThat(facade.checkBlockedPairs(List.of(new BlockPair(null, 10L)))).isEmpty();

        verifyNoInteractions(api);
    }

    @Test
    void checkBlockedPairsReturnsRemotePayloadAndDeduplicates() {
        BlockPair blocked = new BlockPair(20L, 10L);
        when(api.findBlockedPairs(any())).thenReturn(ApiResponse.ok(Set.of(blocked)));

        // List.of 不接受 null，这里用 Arrays.asList 才能真正覆盖「半空 Pair 被过滤」
        assertThat(facade.checkBlockedPairs(Arrays.asList(blocked, blocked, null))).containsExactly(blocked);
        verify(api).findBlockedPairs(List.of(blocked));
    }

    // ===== listBlockedRelationIds：读路径 fail-open =====

    @Test
    void listBlockedRelationIdsSkipsRpcForGuest() {
        assertThat(facade.listBlockedRelationIds(null)).isEmpty();

        verifyNoInteractions(api);
    }

    @Test
    void listBlockedRelationIdsFailsOpenOnTransportError() {
        when(api.listBlockedRelationIds(7L)).thenThrow(transportError());

        assertThat(facade.listBlockedRelationIds(7L)).isEmpty();
    }

    @Test
    void listBlockedRelationIdsReturnsRemotePayload() {
        when(api.listBlockedRelationIds(7L)).thenReturn(ApiResponse.ok(List.of(2L, 3L)));

        assertThat(facade.listBlockedRelationIds(7L)).containsExactly(2L, 3L);
    }

    private static FeignException feignError(int status, String body) {
        return new FeignException(status, "remote error", request(),
                body.getBytes(StandardCharsets.UTF_8), Map.of()) {
        };
    }

    private static FeignException transportError() {
        return new FeignException(-1, "connect timed out", request(), null, Map.of()) {
        };
    }

    private static feign.Request request() {
        return feign.Request.create(feign.Request.HttpMethod.GET,
                "http://stellar-identity/internal/users/7", Map.of(), (byte[]) null, StandardCharsets.UTF_8);
    }
}
