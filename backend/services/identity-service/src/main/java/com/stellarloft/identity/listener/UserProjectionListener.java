package com.stellarloft.identity.listener;

import com.stellarloft.identity.event.UserProjectionChangedEvent;
import com.stellarloft.identity.event.UserProjectionDeletedEvent;
import com.stellarloft.identity.outbox.UserProjectionOutbox;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 用户投影事件 → Outbox。
 *
 * <p>刻意使用同步 {@code @EventListener}（不是 {@code @TransactionalEventListener}）：
 * 必须在业务写事务内落 Outbox，才能保证「用户行改了但投影事件丢了」不会发生；
 * AFTER_COMMIT 会让 Outbox 写入脱离事务，进程崩溃即永久丢事件。
 */
@Component
@RequiredArgsConstructor
public class UserProjectionListener {

    private final UserProjectionOutbox userProjectionOutbox;

    @EventListener
    public void onChanged(UserProjectionChangedEvent event) {
        userProjectionOutbox.sync(event.user());
    }

    @EventListener
    public void onDeleted(UserProjectionDeletedEvent event) {
        userProjectionOutbox.syncDeleted(event.userId(), event.username(), event.nickname());
    }
}
