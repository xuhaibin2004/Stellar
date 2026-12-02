package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 注销参与者（order=50）：双向删除关注关系，并对对方粉丝 / 关注数做 GREATEST -1 扣减。
 */
@Component
@RequiredArgsConstructor
public class FollowCleanupParticipant implements UserDeletionParticipant {

    private final UserFollowMapper userFollowMapper;
    private final UserMapper userMapper;
    private final UserSnapshotCache userSnapshotCache;

    @Override
    public int order() {
        return 50;
    }

    @Override
    public String name() {
        return "follow-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        List<UserFollow> follows = userFollowMapper.selectList(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, userId)
                .or()
                .eq(UserFollow::getFolloweeId, userId));
        // 与 FollowServiceImpl.follow/unfollow 共用「按用户 ID 升序加锁」的锁序，
        // 避免注销清理与并发关注形成 AB-BA 死锁。
        Set<Long> userIds = new LinkedHashSet<>();
        userIds.add(userId);
        follows.forEach(row -> {
            userIds.add(row.getFollowerId());
            userIds.add(row.getFolloweeId());
        });
        List<Long> ordered = new ArrayList<>(userIds);
        ordered.sort(Comparator.naturalOrder());
        for (Long id : ordered) {
            userMapper.selectByIdForUpdate(id);
        }
        // 加锁后用当前读重查：覆盖初始读取之后、加锁之前提交的并发关注。
        // RR 下普通 SELECT 仍读旧快照，会把这段窗口内新增的关系漏掉。
        follows = userFollowMapper.selectByUserForUpdate(userId);
        Set<Long> evictIds = new LinkedHashSet<>(ordered);
        for (UserFollow row : follows) {
            evictIds.add(row.getFollowerId());
            evictIds.add(row.getFolloweeId());
            if (userId.equals(row.getFollowerId())) {
                userMapper.decrementFollowerCount(row.getFolloweeId());
            }
            if (userId.equals(row.getFolloweeId())) {
                userMapper.decrementFollowingCount(row.getFollowerId());
            }
        }
        if (!follows.isEmpty()) {
            userFollowMapper.delete(new LambdaQueryWrapper<UserFollow>()
                    .eq(UserFollow::getFollowerId, userId)
                    .or()
                    .eq(UserFollow::getFolloweeId, userId));
        }
        evictIds.forEach(userSnapshotCache::evictAfterCommit);
    }
}
