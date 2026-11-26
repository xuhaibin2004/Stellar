package com.stellarloft.identity.service;

import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.common.cache.UserSnapshotCache;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 注销参与者（order=100，必须最后执行）：匿名化账号 PII 释放唯一键并逻辑删除用户行。
 */
@Component
@RequiredArgsConstructor
public class UserAnonymizeParticipant implements UserDeletionParticipant {

    private final UserMapper userMapper;
    private final UserSnapshotCache userSnapshotCache;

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
    }
}
