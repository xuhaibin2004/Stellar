package com.stellarloft.identity.outbox;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 用户资料投影事件出口（identity → content）。
 *
 * <p>与其它 Outbox 写入一样，必须在业务写事务内调用：投影事件与用户行同提交、同回滚。
 * {@code aggregateKey = "user:" + userId} 由 {@code OutboxDispatcher} 保证同一用户的事件
 * 按写入顺序投递；{@code version} 再做一次乱序兜底。
 *
 * <p>只同步「可见性相关」字段。邮箱 / 手机号 / 密码哈希等隐私字段绝不进入该事件。
 */
@Component
@RequiredArgsConstructor
public class UserProjectionOutbox {

    private final OutboxWriter outboxWriter;
    private final UserMapper userMapper;

    public void sync(User user) {
        if (user == null || user.getId() == null) {
            return;
        }
        append(user.getId(), user.getUsername(), user.getNickname(), user.getAvatarUrl(),
                user.getRole(), user.getStatus(), Integer.valueOf(1).equals(user.getDeleted()));
    }

    /**
     * 注销投影：账号行随后会被逻辑删除，{@code selectById} 再也读不到，
     * 因此由调用方在匿名化后显式给出「已注销」快照。
     */
    public void syncDeleted(Long userId, String username, String nickname) {
        append(userId, username, nickname, null, User.ROLE_USER, User.STATUS_DISABLED, true);
    }

    private void append(Long userId, String username, String nickname, String avatarUrl,
                        String role, String status, boolean deleted) {
        UserProfileSyncedEvent event = new UserProfileSyncedEvent(userId, username, nickname, avatarUrl,
                role, status, deleted, ProjectionVersionGenerator.next(userMapper));
        outboxWriter.append("identity", "USER_PROJECTION_SYNC", "UserProfileSynced",
                "user:" + userId, event);
    }
}
