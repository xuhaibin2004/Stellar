package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.cache.BlockCache;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.vo.BlockedUserItem;
import com.stellarloft.identity.converter.UserBlockConverter;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserBlockMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 屏蔽服务实现。
 *
 * <p>只依赖三个 Mapper + {@link UserSnapshotCache} + {@link BlockCache} + {@link BlockPrimaryReader}，
 * <b>不注入 UserService / FollowService</b>——
 * UserServiceImpl 组装公开主页时要反向调用 {@link #isBlocked}，FollowServiceImpl 又要注入本接口做关注拦截，
 * 注入它们会成环。取关逻辑因此直接操作 {@link UserFollowMapper} 与 {@link UserMapper}，
 * 与 {@code FollowCleanupParticipant} 完全同构。
 *
 * <p>幂等两层：应用层先查是否已拉黑，数据库唯一键 uk_blocker_blocked 兜底并发。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BlockServiceImpl implements BlockService {

    /**
     * {@link #findBlockedPairs} 单次 OR 查询的 Pair 上限。
     *
     * <p>每个 Pair 展开成一组 {@code (blocker_id = ? AND blocked_id = ?)}。条件太多时优化器会放弃
     * {@code uk_blocker_blocked} 的点查、退化成全表扫描；切片后每片仍是等值唯一索引访问。
     */
    private static final int MAX_PAIRS_PER_QUERY = 100;

    private final UserBlockMapper userBlockMapper;
    private final UserFollowMapper userFollowMapper;
    private final UserMapper userMapper;
    private final UserSnapshotCache userSnapshotCache;
    private final BlockCache blockCache;
    private final BlockPrimaryReader blockPrimaryReader;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 拉黑：幂等，并在同一事务内自动解除双方既有的双向关注关系。
     *
     * <p><b>为什么要自动取关</b>：否则 B 被 A 拉黑后仍留在 A 的粉丝列表与关注流里（「幽灵粉丝」），
     * 而 {@code listFolloweeIds} 走的是缓存/DB 的关注关系，读路径又不在本轮拦截范围内，
     * 拉黑就形同虚设。
     *
     * <p><b>为什么取关前必须用当前读</b>：{@link #isBlocked} 是一次普通（一致性）读，RR 下它一执行
     * 就确定了本事务的快照；随后的取关重查若也用普通 SELECT，会沿用同一快照，看不到
     * 「快照建立之后、本事务提交之前」刚提交的并发关注，造成取关漏删 + 粉丝/关注计数错位。
     * 因此重查必须是 {@code selectPairForUpdate} 当前读。
     *
     * <p><b>锁序</b>：与 {@code FollowServiceImpl.follow/unfollow}、
     * {@code FollowCleanupParticipant.deleteUserData} 共用「按用户 ID 升序锁定 t_user 行」的
     * 全库唯一锁序，因此「A 拉黑 B」与「B 关注 A」在数据库层面完全串行化：
     * 不可能同时提交出「已拉黑」且「仍互关」的矛盾状态，也不会形成 AB-BA 死锁。
     */
    @Override
    @Transactional
    public void block(Long blockerId, Long blockedId) {
        if (blockerId == null || blockedId == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "用户 ID 不能为空");
        }
        if (blockerId.equals(blockedId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能拉黑自己");
        }
        // 按 ID 升序加行锁：目标不存在时（锁定读天然过滤 deleted = 0）抛 404，与原 requireUser 等价
        Map<Long, User> locked = lockUsersInOrder(blockerId, blockedId);
        // 发起方与目标都必须存在。只校验目标会在发起方「并发注销」时写出孤儿 t_user_block 行：
        // 注销事务拿到用户行锁后逻辑删除，本事务的锁定读返回 null，但此前已读到过旧快照。
        // 与 FollowServiceImpl.follow 的存在性校验口径保持一致。
        if (locked.get(blockedId) == null || locked.get(blockerId) == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }

        // 幂等判定必须直查 DB：对外 isBlocked 已走缓存，重复拉黑不能被缓存陈旧值影响
        boolean alreadyBlocked = userBlockMapper.selectCount(new LambdaQueryWrapper<UserBlock>()
                .eq(UserBlock::getBlockerId, blockerId)
                .eq(UserBlock::getBlockedId, blockedId)) > 0;
        if (!alreadyBlocked) {
            assertBlockCapacity(blockerId);
        }
        // 幂等检查放在取关之后：历史上「已拉黑但仍互关」的脏数据在重复拉黑时也能被顺带清理
        boolean followsRemoved = removeMutualFollows(blockerId, blockedId);
        if (alreadyBlocked) {
            if (followsRemoved) {
                log.info("重复拉黑，顺带清理遗留关注: blockerId={}, blockedId={}", blockerId, blockedId);
            }
            BlockMetrics.recordOperation("block", "idempotent");
            return;
        }

        UserBlock relation = new UserBlock();
        relation.setBlockerId(blockerId);
        relation.setBlockedId(blockedId);
        boolean inserted = false;
        try {
            userBlockMapper.insert(relation);
            inserted = true;
        } catch (DuplicateKeyException e) {
            // 并发双请求：唯一键兜底，按「已拉黑」处理
            log.info("拉黑并发冲突，按已拉黑处理: blockerId={}, blockedId={}", blockerId, blockedId);
            BlockMetrics.recordOperation("block", "duplicate_race");
        }
        if (inserted) {
            BlockMetrics.recordOperation("block", "created");
            eventPublisher.publishEvent(new UserBlockedEvent(blockerId, blockedId));
        }
        blockCache.evictPairAfterCommit(blockerId, blockedId);
        log.info("拉黑: blockerId={}, blockedId={}, followsRemoved={}", blockerId, blockedId, followsRemoved);
    }

    @Override
    @Transactional
    public void unblock(Long blockerId, Long blockedId) {
        if (blockerId == null || blockedId == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "用户 ID 不能为空");
        }
        if (blockerId.equals(blockedId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能拉黑自己");
        }
        int deleted = userBlockMapper.delete(new LambdaQueryWrapper<UserBlock>()
                .eq(UserBlock::getBlockerId, blockerId)
                .eq(UserBlock::getBlockedId, blockedId));
        if (deleted > 0) {
            BlockMetrics.recordOperation("unblock", "deleted");
            blockCache.evictPairAfterCommit(blockerId, blockedId);
            log.info("解除拉黑: blockerId={}, blockedId={}", blockerId, blockedId);
        } else {
            BlockMetrics.recordOperation("unblock", "noop");
        }
        // 幂等：本来就没拉黑，直接成功
    }

    @Override
    public boolean isBlocked(Long blockerId, Long blockedId) {
        // 游客（viewerId=null）恒 false；显式 Java 分支，禁止 eq(col, null)
        if (blockerId == null || blockedId == null) {
            return false;
        }
        return blockCache.out(blockerId, blockPrimaryReader::queryOut).contains(blockedId);
    }

    @Override
    public BlockDirection checkDirection(Long actorId, Long targetId) {
        if (actorId == null || targetId == null || actorId.equals(targetId)) {
            return BlockDirection.NONE;
        }
        boolean actorBlocksTarget = blockCache.out(actorId, blockPrimaryReader::queryOut).contains(targetId);
        boolean targetBlocksActor = blockCache.out(targetId, blockPrimaryReader::queryOut).contains(actorId);
        if (actorBlocksTarget && targetBlocksActor) {
            return BlockDirection.MUTUAL;
        }
        if (targetBlocksActor) {
            return BlockDirection.BLOCKED_BY_TARGET;
        }
        if (actorBlocksTarget) {
            return BlockDirection.BLOCKED_BY_ACTOR;
        }
        return BlockDirection.NONE;
    }

    @Override
    public List<Long> listBlockedRelationIds(Long userId, int limit) {
        if (userId == null || limit <= 0) {
            return List.of();
        }
        LinkedHashSet<Long> merged = new LinkedHashSet<>(
                blockCache.out(userId, blockPrimaryReader::queryOut));
        merged.addAll(blockCache.in(userId, blockPrimaryReader::queryIn));
        return merged.stream().limit(limit).toList();
    }

    @Override
    public Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs) {
        if (pairs == null || pairs.isEmpty()) {
            return Set.of();
        }
        List<BlockPair> distinct = pairs.stream()
                .filter(Objects::nonNull)
                .filter(pair -> pair.blockerId() != null && pair.blockedId() != null)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Set.of();
        }
        long blockerCount = distinct.stream().map(BlockPair::blockerId).distinct().count();
        if (blockerCount <= 10) {
            // 低基数：按 blocker 复用 out 缓存（最多 10 次缓存读取 / 回源）
            Map<Long, List<Long>> outByBlocker = new HashMap<>();
            Set<BlockPair> blocked = new LinkedHashSet<>();
            for (BlockPair pair : distinct) {
                List<Long> out = outByBlocker.computeIfAbsent(pair.blockerId(),
                        id -> blockCache.out(id, blockPrimaryReader::queryOut));
                if (out.contains(pair.blockedId())) {
                    blocked.add(pair);
                }
            }
            return blocked;
        }
        // 高基数：OR 链的长度直接决定优化器能否走 uk_blocker_blocked。几百个 OR 条件时
        // MySQL 会退化成全表扫描（每个分片都是独立的唯一索引点查），因此按固定上限切片后合并。
        // 同时绕过缓存，避免为大量一次性 blocker 生成短命缓存键。
        Set<BlockPair> blocked = new LinkedHashSet<>();
        for (int start = 0; start < distinct.size(); start += MAX_PAIRS_PER_QUERY) {
            int end = Math.min(start + MAX_PAIRS_PER_QUERY, distinct.size());
            blocked.addAll(blockPrimaryReader.queryPairBatch(distinct.subList(start, end)));
        }
        return blocked;
    }

    @Override
    public PageResult<BlockedUserItem> pageBlocked(Long userId, int page, int pageSize) {
        requireUser(userId);
        Page<UserBlock> result = userBlockMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<UserBlock>()
                        .eq(UserBlock::getBlockerId, userId)
                        .orderByDesc(UserBlock::getCreatedAt)
                        .orderByDesc(UserBlock::getId));
        // 一次批量取用户信息（禁止 N+1）；只取公开字段，不含 email/phone/status
        Map<Long, User> users = result.getRecords().isEmpty() ? Map.of()
                : userMapper.selectBatchIds(
                        result.getRecords().stream().map(UserBlock::getBlockedId).toList()).stream()
                        .collect(Collectors.toMap(User::getId, Function.identity()));
        List<BlockedUserItem> items = result.getRecords().stream()
                .map(row -> UserBlockConverter.toItem(row, users.get(row.getBlockedId())))
                .filter(Objects::nonNull)
                .toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    // ===== 内部辅助 =====

    /** 单用户屏蔽上限；重复拉黑在调用前已短路，因此不会受此上限阻塞 */
    private void assertBlockCapacity(Long blockerId) {
        long blockedCount = userBlockMapper.selectCount(new LambdaQueryWrapper<UserBlock>()
                .eq(UserBlock::getBlockerId, blockerId));
        if (blockedCount >= UserBlock.MAX_BLOCKED) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "最多屏蔽 " + UserBlock.MAX_BLOCKED + " 人");
        }
    }

    /**
     * 物理删除两人之间两个方向的关注关系，并精准回扣粉丝 / 关注计数。
     *
     * @return 是否真的删掉了关系（供调用方决定日志与缓存驱逐）
     */
    private boolean removeMutualFollows(Long blockerId, Long blockedId) {
        // 持锁后的当前读：覆盖「isBlocked 建立快照之后」提交的并发关注
        List<UserFollow> relations = userFollowMapper.selectPairForUpdate(blockerId, blockedId);
        if (relations == null || relations.isEmpty()) {
            return false;
        }
        for (UserFollow row : relations) {
            // 每条关注行各扣一侧粉丝数、一侧关注数；两个方向共 4 次原子更新，GREATEST 防负数
            userMapper.adjustFollowerCount(row.getFolloweeId(), -1);
            userMapper.adjustFollowingCount(row.getFollowerId(), -1);
        }
        userFollowMapper.delete(new LambdaQueryWrapper<UserFollow>()
                // 两组 AND 条件必须各自成括号，再整体 OR：不依赖 SQL 的 AND 优先级，
                // 避免任何「拼串漏括号 → 删掉不该删的关注」的回归
                .and(w -> w.nested(a -> a.eq(UserFollow::getFollowerId, blockerId)
                                .eq(UserFollow::getFolloweeId, blockedId))
                        .or(b -> b.eq(UserFollow::getFollowerId, blockedId)
                                .eq(UserFollow::getFolloweeId, blockerId))));
        // 计数变了：双方的用户快照（含 followees 列表与粉丝数）必须失效
        userSnapshotCache.evictAfterCommit(blockerId);
        userSnapshotCache.evictAfterCommit(blockedId);
        log.info("拉黑自动双向取关: blockerId={}, blockedId={}, rows={}", blockerId, blockedId, relations.size());
        return true;
    }

    private User requireUser(Long userId) {
        return Optional.ofNullable(userMapper.selectById(userId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
    }

    /**
     * 按用户 ID 升序加行锁（与 FollowServiceImpl 的同名方法保持完全一致的锁序）。
     * 不存在的用户跳过，由调用方按业务语义处理。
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
}
