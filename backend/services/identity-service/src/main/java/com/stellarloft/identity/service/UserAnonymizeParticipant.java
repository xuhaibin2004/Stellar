package com.stellarloft.identity.service;

import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.event.UserProjectionDeletedEvent;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.common.cache.UserSnapshotCache;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 注销参与者（order=100，必须最后执行）：匿名化账号 PII 释放唯一键并逻辑删除用户行。
 *
 * <p>删除后 content 域必须立刻把该用户视为「不可见作者」：匿名化与投影事件都在同一事务内，
 * 事件由 {@code UserProjectionListener} 转成 Outbox，不会因后续 RPC 失败而丢。
 */
@Component
@RequiredArgsConstructor
public class UserAnonymizeParticipant implements UserDeletionParticipant {

    private final UserMapper userMapper;
    private final UserSnapshotCache userSnapshotCache;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public int order() {
        return 100;
    }

    @Override
    public String name() {
        return "user-anonymize";
    }

    @Override
    public void deleteUserData(Long userId) {
        userMapper.anonymizeForDeletion(userId);
        userMapper.deleteById(userId);
        userSnapshotCache.evictAfterCommit(userId);
        userSnapshotCache.evictUsernameIndexAfterCommit();
        // 与匿名化同事务：投影侧立即标记 deleted=1 / DISABLED，内容列表随即隐藏该作者
        eventPublisher.publishEvent(new UserProjectionDeletedEvent(
                userId, "deleted_" + userId, "已注销用户"));
    }
}
