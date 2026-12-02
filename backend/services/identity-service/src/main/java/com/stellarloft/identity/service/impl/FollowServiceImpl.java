package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.identity.listener.BadgeEvaluationEvent;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.api.UserCard;
import com.stellarloft.identity.converter.UserFollowConverter;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.vo.FollowResultResponse;
import com.stellarloft.identity.vo.FollowUserResponse;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.FollowService;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 关注服务实现。
 *
 * <p>幂等两层：应用层先查是否已关注，数据库唯一键 uk_follow 兜底并发。
 * 计数用原子 SQL（GREATEST 兜底不为负），与关注记录的写入同一事务。
 *
 * <p>拉黑拦截：{@link #follow} 在拿到用户行锁后双向校验拉黑关系，命中即 409/20005，
 * 不写关注行、不增计数、不触发徽章。取消关注 <b>不</b>拦截——撤回历史关系必须始终可用，
 * 否则互黑后用户无法清理自己的关注配额。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FollowServiceImpl implements FollowService {

    private final UserFollowMapper userFollowMapper;
    private final UserMapper userMapper;
    private final UserService userService;
    private final BlockService blockService;
    private final ApplicationEventPublisher eventPublisher;
    private final UserSnapshotCache userSnapshotCache;

    @Override
    @Transactional
    public FollowResultResponse follow(Long followerId, Long followeeId) {
        if (followerId.equals(followeeId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能关注自己");
        }
        // 先按 ID 升序锁定双方，避免 A→B 与 B→A 并发关注形成 AB-BA 死锁。
        Map<Long, User> locked = lockUsersInOrder(followerId, followeeId);
        User target = locked.get(followeeId);
        User self = locked.get(followerId);
        if (target == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        if (!User.STATUS_ACTIVE.equals(target.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        if (self == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }

        // 拉黑拦截必须在拿到用户行锁之后：BlockServiceImpl.block 与这里锁同一对 t_user 行，
        // 两者在数据库层面串行化，不可能同时提交「A 拉黑 B」与「B 关注 A」。
        // 本事务此前只有锁定读、没有一致性读，因此这次普通 SELECT 的 read view 在加锁后建立，
        // 必然看到已提交的拉黑记录（不像 block() 那样需要额外的 FOR UPDATE 当前读）。
        assertNotBlocked(followerId, followeeId);

        // 幂等：已关注直接返回当前状态（不重复计数、不重复通知）
        if (isFollowed(followerId, followeeId)) {
            return new FollowResultResponse(true, followerCountOf(target));
        }

        // 持有 self 行锁后再计数：同一关注者的并发关注被串行化，MAX_FOLLOWING 不再 TOCTOU。
        if (followingCountOf(self) >= UserFollow.MAX_FOLLOWING) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "最多关注 " + UserFollow.MAX_FOLLOWING + " 人");
        }

        UserFollow relation = new UserFollow();
        relation.setFollowerId(followerId);
        relation.setFolloweeId(followeeId);
        try {
            userFollowMapper.insert(relation);
        } catch (DuplicateKeyException e) {
            // 并发双请求：唯一键兜底，按「已关注」处理，绝不重复加计数
            log.info("关注并发冲突，按已关注处理: followerId={}, followeeId={}", followerId, followeeId);
            return new FollowResultResponse(true, followerCountOf(requireUser(followeeId)));
        }

        userMapper.adjustFollowerCount(followeeId, 1);
        userMapper.adjustFollowingCount(followerId, 1);
        // 粉丝徽章（FOLLOWERS_10）：关注事务提交后异步评估被关注者（只增不撤）
        eventPublisher.publishEvent(new BadgeEvaluationEvent(followeeId));
        eventPublisher.publishEvent(new UserFollowedEvent(followerId, followeeId));
        userSnapshotCache.evictAfterCommit(followerId);
        userSnapshotCache.evictAfterCommit(followeeId);

        log.info("关注: followerId={}, followeeId={}", followerId, followeeId);
        return new FollowResultResponse(true, followerCountOf(requireUser(followeeId)));
    }

    @Override
    @Transactional
    public FollowResultResponse unfollow(Long followerId, Long followeeId) {
        if (followerId.equals(followeeId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能取消关注自己");
        }
        // 对端可能已注销：注销清理后仍允许移除残留关系，不能因 404 永久占用关注名额。
        Map<Long, User> locked = lockUsersInOrder(followerId, followeeId);
        User self = locked.get(followerId);
        if (self == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        User target = locked.get(followeeId);

        int deleted = userFollowMapper.delete(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, followerId)
                .eq(UserFollow::getFolloweeId, followeeId));
        if (deleted > 0) {
            if (target != null) {
                userMapper.adjustFollowerCount(followeeId, -1);
            }
            userMapper.adjustFollowingCount(followerId, -1);
            userSnapshotCache.evictAfterCommit(followerId);
            if (target != null) {
                userSnapshotCache.evictAfterCommit(followeeId);
            }
            log.info("取消关注: followerId={}, followeeId={}", followerId, followeeId);
            return new FollowResultResponse(false, target == null ? 0 : followerCountOf(requireUser(followeeId)));
        }
        // 幂等：本来就没关注
        return new FollowResultResponse(false, target == null ? 0 : followerCountOf(target));
    }

    @Override
    public PageResult<FollowUserResponse> pageFollowers(Long userId, int page, int pageSize) {
        return pageFollowers(userId, page, pageSize, null);
    }

    @Override
    public PageResult<FollowUserResponse> pageFollowers(Long userId, int page, int pageSize, Long viewerId) {
        requireUser(userId);
        assertCanViewRelations(userId, viewerId, "对方已限制查看关注列表");
        LambdaQueryWrapper<UserFollow> wrapper = new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFolloweeId, userId)
                .orderByDesc(UserFollow::getCreatedAt)
                .orderByDesc(UserFollow::getId);
        if (viewerId != null) {
            List<Long> blockedIds = blockService.listBlockedRelationIds(viewerId, 1000);
            if (!blockedIds.isEmpty()) {
                wrapper.notIn(UserFollow::getFollowerId, blockedIds);
            }
        }
        Page<UserFollow> result = userFollowMapper.selectPage(new Page<>(page, pageSize),
                wrapper);
        // 一次批量取用户信息（禁止 N+1）；关注者账号已注销时该条跳过
        Map<Long, UserCard> cards = userService.findCards(
                result.getRecords().stream().map(UserFollow::getFollowerId).toList());
        List<FollowUserResponse> items = result.getRecords().stream()
                .map(row -> UserFollowConverter.toResponse(cards.get(row.getFollowerId()), row.getCreatedAt()))
                .filter(Objects::nonNull)
                .toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<FollowUserResponse> pageFollowing(Long userId, int page, int pageSize) {
        return pageFollowing(userId, page, pageSize, null);
    }

    @Override
    public PageResult<FollowUserResponse> pageFollowing(Long userId, int page, int pageSize, Long viewerId) {
        requireUser(userId);
        assertCanViewRelations(userId, viewerId, "对方已限制查看关注列表");
        LambdaQueryWrapper<UserFollow> wrapper = new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, userId)
                .orderByDesc(UserFollow::getCreatedAt)
                .orderByDesc(UserFollow::getId);
        if (viewerId != null) {
            List<Long> blockedIds = blockService.listBlockedRelationIds(viewerId, 1000);
            if (!blockedIds.isEmpty()) {
                wrapper.notIn(UserFollow::getFolloweeId, blockedIds);
            }
        }
        Page<UserFollow> result = userFollowMapper.selectPage(new Page<>(page, pageSize),
                wrapper);
        Map<Long, UserCard> cards = userService.findCards(
                result.getRecords().stream().map(UserFollow::getFolloweeId).toList());
        List<FollowUserResponse> items = result.getRecords().stream()
                .map(row -> UserFollowConverter.toResponse(cards.get(row.getFolloweeId()), row.getCreatedAt()))
                .filter(Objects::nonNull)
                .toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    // ===== 内部辅助 =====

    private void assertCanViewRelations(Long userId, Long viewerId, String message) {
        if (viewerId != null && !viewerId.equals(userId)) {
            BlockDirection direction = blockService.checkDirection(viewerId, userId);
            if (direction != BlockDirection.NONE) {
                BlockMetrics.recordIntercepted("identity", "follow_list", direction);
                throw new BizException(ErrorCode.FORBIDDEN, message);
            }
        }
    }

    private User requireUser(Long userId) {
        return Optional.ofNullable(userMapper.selectById(userId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
    }

    /**
     * 按用户 ID 升序加行锁，作为关注、取消关注与注销清理的唯一锁序。
     * 不存在的用户跳过（取消关注/清理场景），由调用方按业务语义处理。
     */
    private Map<Long, User> lockUsersInOrder(Long firstId, Long secondId) {
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(firstId);
        ids.add(secondId);
        List<Long> ordered = new ArrayList<>(ids);
        ordered.sort(Comparator.naturalOrder());
        Map<Long, User> locked = new java.util.HashMap<>();
        for (Long id : ordered) {
            User user = userMapper.selectByIdForUpdate(id);
            if (user != null) {
                locked.put(id, user);
            }
        }
        return locked;
    }

    private boolean isFollowed(Long followerId, Long followeeId) {
        return userFollowMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, followerId)
                .eq(UserFollow::getFolloweeId, followeeId)) > 0;
    }

    /**
     * 双向拉黑拦截：任一方向存在拉黑记录都不能关注。
     *
     * <p>两个方向作为同一次权威查询提交，避免只查「对方拉黑我」而漏掉「我拉黑对方」。
     * 判定优先级对齐 {@code MessageServiceImpl}：先报「对方限制了你」，再报「你已拉黑对方」。
     *
     * <p>不吞异常：查询失败时上抛，让本次关注失败而不是放行——与写路径 fail-closed 口径一致。
     */
    private void assertNotBlocked(Long followerId, Long followeeId) {
        Set<BlockPair> blocked = blockService.findBlockedPairs(List.of(
                new BlockPair(followeeId, followerId), new BlockPair(followerId, followeeId)));
        boolean targetBlocked = blocked.contains(new BlockPair(followeeId, followerId));
        boolean actorBlocked = blocked.contains(new BlockPair(followerId, followeeId));
        if (targetBlocked || actorBlocked) {
            BlockMetrics.recordIntercepted("identity", "follow", targetBlocked, actorBlocked);
        }
        if (targetBlocked) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "对方已限制你的关注");
        }
        if (actorBlocked) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "你已拉黑对方，请先解除");
        }
    }

    /** 计数列在 V4 起有默认值 0；历史极端情况下为 null 时按 0 处理 */
    private static int followerCountOf(User user) {
        return user.getFollowerCount() == null ? 0 : user.getFollowerCount();
    }

    private static int followingCountOf(User user) {
        return user.getFollowingCount() == null ? 0 : user.getFollowingCount();
    }
}
