package com.stellarloft.content.listener;

import com.stellarloft.common.outbox.OutboxWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 用户派生统计 / 声望 / 徽章同步的 Outbox 记录器。
 *
 * <p>同步 {@link EventListener} 在业务事务内执行：每条命令写一行 Outbox，与内容写入同提交、
 * 同回滚。跨进程投递由 {@code ContentOutboxRelayJob} 至少一次重试，消费端按 event_id 幂等。
 */
@Component
@RequiredArgsConstructor
public class UserSyncEventListener {

    private final OutboxWriter outboxWriter;

    @EventListener
    public void onSync(UserInteractionSyncEvent event) {
        if (event == null || event.commands() == null) {
            return;
        }
        for (UserInteractionSyncEvent.Command command : event.commands()) {
            outboxWriter.append("content", "IDENTITY_COMMAND",
                    command.getClass().getSimpleName(),
                    "user:" + userIdOf(command),
                    command);
        }
    }

    private static Long userIdOf(UserInteractionSyncEvent.Command command) {
        if (command instanceof UserInteractionSyncEvent.AdjustPostCount c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.AdjustLikeReceivedCount c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.AdjustAnswerCount c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.AdjustQuestionCount c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.AdjustReputation c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.RevokePostInteractions c) {
            return c.authorId();
        }
        if (command instanceof UserInteractionSyncEvent.RevokeAnswerInteractions c) {
            return c.authorId();
        }
        if (command instanceof UserInteractionSyncEvent.AwardBadge c) {
            return c.userId();
        }
        return 0L;
    }
}
