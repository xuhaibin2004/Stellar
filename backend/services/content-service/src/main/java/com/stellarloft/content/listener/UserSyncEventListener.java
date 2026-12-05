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
            // 先判空再取 class：否则 command.getClass() 会先抛 NPE，掩盖真正的配置错误
            if (command == null) {
                throw new IllegalStateException("UserInteractionSyncEvent.Command 不能为 null");
            }
            outboxWriter.append("content", "IDENTITY_COMMAND",
                    command.getClass().getSimpleName(),
                    "user:" + userIdOf(command),
                    command);
        }
    }

    private static Long userIdOf(UserInteractionSyncEvent.Command command) {
        if (command == null) {
            throw new IllegalStateException("UserInteractionSyncEvent.Command 不能为 null");
        }
        if (command instanceof UserInteractionSyncEvent.AdjustPostCount c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.AdjustLikeReceivedCount c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.AdjustAnswerCount c) {
            return c.userId();
        }
        if (command instanceof UserInteractionSyncEvent.AdjustAcceptedAnswerCount c) {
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
        // 新增命令若忘了在这里登记，宁可让 Outbox 写入失败（业务事务回滚），
        // 也不能静默落到 user:0：那会让全站所有用户的事件串进同一条 aggregate_key，
        // 既丢失「同用户严格保序」，又制造队首串行阻塞。
        throw new IllegalStateException("未登记的 UserInteractionSyncEvent.Command: "
                + command.getClass().getName());
    }
}
