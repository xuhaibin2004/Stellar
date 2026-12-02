package com.stellarloft.content.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.identity.api.BlockPair;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ContentBlockGuard} 单测：零 RPC 短路、双向 Pair 同批提交、判定优先级、fail-closed 上抛。
 */
class ContentBlockGuardTest {

    private static final long ACTOR = 10L;

    private UserFacade userFacade;
    private ContentBlockGuard guard;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        userFacade = mock(UserFacade.class);
        guard = new ContentBlockGuard(userFacade);
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
        meterRegistry = new SimpleMeterRegistry();
        Metrics.addRegistry(meterRegistry);
    }

    @AfterEach
    void tearDown() {
        Metrics.removeRegistry(meterRegistry);
        meterRegistry.close();
    }

    @Test
    void nullActorShortCircuitsWithoutRpc() {
        guard.assertNotBlocked(null, 20L);
        verifyNoInteractions(userFacade);
    }

    @Test
    void selfTargetShortCircuitsWithoutRpc() {
        // 自互动（自己的帖子点赞 / 自己的回答投票）不该产生任何跨服务调用
        guard.assertNotBlocked(ACTOR, ACTOR);
        guard.assertNotBlocked(ACTOR, (Long) null);
        guard.assertNotBlocked(ACTOR);
        guard.assertNotBlocked(ACTOR, ACTOR, null, ACTOR);
        verifyNoInteractions(userFacade);
    }

    @Test
    void submitsBothDirectionsPerTargetInOneBatch() {
        guard.assertNotBlocked(ACTOR, 20L, 30L, 20L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<BlockPair>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(userFacade).checkBlockedPairs(captor.capture());
        // 去重后每个目标两个方向，一次请求提交
        assertThat(captor.getValue()).containsExactlyInAnyOrder(
                new BlockPair(20L, ACTOR), new BlockPair(ACTOR, 20L),
                new BlockPair(30L, ACTOR), new BlockPair(ACTOR, 30L));
    }

    @Test
    void targetBlockingActorWinsOverActorBlockingTarget() {
        // 互黑时优先报「对方限制了你」，与 MessageServiceImpl 的口径一致
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(
                new BlockPair(20L, ACTOR), new BlockPair(ACTOR, 20L)));

        assertThatThrownBy(() -> guard.assertNotBlocked(ACTOR, 20L))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        assertThat(intercepted("mutual")).isEqualTo(1.0);
    }

    @Test
    void actorBlockingTargetReportsItsOwnMessage() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(ACTOR, 20L)));

        assertThatThrownBy(() -> guard.assertNotBlocked(ACTOR, 20L))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.ACTOR_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        assertThat(intercepted("by_actor")).isEqualTo(1.0);
    }

    @Test
    void unrelatedTargetsPassThrough() {
        // 只有其中一个目标被拉黑时，命中那个就拒绝——即使其他目标干净
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(30L, ACTOR)));

        assertThatThrownBy(() -> guard.assertNotBlocked(ACTOR, 20L, 30L))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE);
    }

    @Test
    void nullResultFromRemoteIsTreatedAsNoBlock() {
        // 防御性：Facade 已保证非 null，但守卫自身不能因 null 抛 NPE 而变成 500
        when(userFacade.checkBlockedPairs(any())).thenReturn(null);

        assertThatCode(() -> guard.assertNotBlocked(ACTOR, 20L)).doesNotThrowAnyException();
    }

    @Test
    void remoteFailurePropagatesSoTheWriteIsRejected() {
        // fail-closed：identity 不可用时必须让写操作失败，绝不能静默放行
        when(userFacade.checkBlockedPairs(any()))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用，请稍后重试"));

        assertThatThrownBy(() -> guard.assertNotBlocked(ACTOR, 20L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void varargsNullArrayShortCircuits() {
        guard.assertNotBlocked(ACTOR, (Long[]) null);
        verifyNoInteractions(userFacade);
    }

    @Test
    void multipleTargetsAreDeduplicatedBeforeRpc() {
        guard.assertNotBlocked(ACTOR, 20L, 20L, 20L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<BlockPair>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(userFacade).checkBlockedPairs(captor.capture());
        assertThat(List.copyOf(captor.getValue())).hasSize(2);
    }

    private double intercepted(String direction) {
        return meterRegistry.get("stellar.block.intercepted")
                .tag("service", "content")
                .tag("scene", "write_guard")
                .tag("direction", direction)
                .counter()
                .count();
    }
}
