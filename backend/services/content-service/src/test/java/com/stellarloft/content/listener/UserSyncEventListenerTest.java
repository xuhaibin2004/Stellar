package com.stellarloft.content.listener;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.identity.api.ReputationAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Outbox aggregateKey 归属回归（垂直拆分 Phase 1 P1-2）。
 *
 * <p>所有 USER_PROJECTION_SYNC / IDENTITY_COMMAND 必须按 {@code "user:" + userId} 分桶：
 * 同用户严格保序、不同用户互不阻塞。任何一条命令落到 {@code "user:0"} 都会让全站事件
 * 串进同一条队首链，既丢序又制造全局串行阻塞。
 */
class UserSyncEventListenerTest {

    private OutboxWriter outboxWriter;
    private UserSyncEventListener listener;

    @BeforeEach
    void setUp() {
        outboxWriter = mock(OutboxWriter.class);
        listener = new UserSyncEventListener(outboxWriter);
    }

    static Stream<Arguments> commands() {
        return Stream.of(
                Arguments.of(new UserInteractionSyncEvent.AdjustPostCount(7L, 1), "user:7"),
                Arguments.of(new UserInteractionSyncEvent.AdjustLikeReceivedCount(7L, 1), "user:7"),
                Arguments.of(new UserInteractionSyncEvent.AdjustAnswerCount(7L, 1), "user:7"),
                // P1-2 的原始缺陷：这条命令曾漏登记，aggregateKey 变成 user:0
                Arguments.of(new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(7L, 1), "user:7"),
                Arguments.of(new UserInteractionSyncEvent.AdjustQuestionCount(7L, 1), "user:7"),
                Arguments.of(new UserInteractionSyncEvent.AdjustReputation(
                        7L, ReputationAction.ANSWER_ACCEPTED, "answer", 11L), "user:7"),
                Arguments.of(new UserInteractionSyncEvent.RevokePostInteractions(9L, 5L, 2, 3), "user:9"),
                Arguments.of(new UserInteractionSyncEvent.RevokeAnswerInteractions(9L, 6L, 4), "user:9"),
                Arguments.of(new UserInteractionSyncEvent.AwardBadge(7L, "FIRST_ANSWER"), "user:7"));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @MethodSource("commands")
    @DisplayName("每条命令的 aggregateKey 都按真实用户分桶，绝不落到 user:0")
    void aggregateKeyIsUserScoped(UserInteractionSyncEvent.Command command, String expectedKey) {
        listener.onSync(new UserInteractionSyncEvent(List.of(command)));

        verify(outboxWriter).append(eq("content"), eq("IDENTITY_COMMAND"),
                eq(command.getClass().getSimpleName()), eq(expectedKey), eq(command));
    }

    @Test
    @DisplayName("同一次事件的多个命令各自按自己的用户分桶")
    void multipleCommandsKeepTheirOwnAggregateKeys() {
        List<UserInteractionSyncEvent.Command> commands = List.of(
                new UserInteractionSyncEvent.AdjustPostCount(7L, 1),
                new UserInteractionSyncEvent.AdjustAnswerCount(8L, 1));

        listener.onSync(new UserInteractionSyncEvent(commands));

        verify(outboxWriter).append("content", "IDENTITY_COMMAND", "AdjustPostCount", "user:7", commands.get(0));
        verify(outboxWriter).append("content", "IDENTITY_COMMAND", "AdjustAnswerCount", "user:8", commands.get(1));
    }

    @Test
    @DisplayName("空事件不写 Outbox")
    void emptyEventWritesNothing() {
        listener.onSync(new UserInteractionSyncEvent(List.of()));

        verifyNoInteractions(outboxWriter);
    }

    @Test
    @DisplayName("命令为 null 时 fail-fast，不静默写 user:0")
    void nullCommandFailsFast() {
        assertThatThrownBy(() -> listener.onSync(new UserInteractionSyncEvent(
                java.util.Collections.singletonList(null))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不能为 null");
        verify(outboxWriter, org.mockito.Mockito.never())
                .append(any(), any(), any(), any(), any());
    }
}
