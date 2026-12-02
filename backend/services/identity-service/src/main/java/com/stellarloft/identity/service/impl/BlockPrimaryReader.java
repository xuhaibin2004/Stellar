package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.cache.BlockCache;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.map.UserBlockMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 屏蔽关系的主库回源读取器。
 *
 * <p><b>为什么读方法声明 {@code readOnly = false}</b>：缓存未命中通常发生在 HTTP GET 请求中，
 * {@code ReadWriteDataSourceConfiguration} 会把没有事务的 GET 路由到 READ 池。主从延迟窗口内
 * 从库可能还看不到刚提交的拉黑关系，一旦把旧值写回缓存，就会在 TTL 内持续放行本该拦截的请求。
 * 声明一个非只读事务会把连接强制路由到 WRITE 池（主库），保证回源值与写入结果一致。
 *
 * <p>本类只做「回源」，不感知缓存键与 TTL；缓存编排留在 {@link BlockCache}。
 */
@Component
@RequiredArgsConstructor
public class BlockPrimaryReader {

    private final UserBlockMapper userBlockMapper;

    /** 我拉黑的用户 ID（按拉黑时间倒序；新写入受 {@link UserBlock#MAX_BLOCKED} 限制） */
    @Transactional(readOnly = false)
    public List<Long> queryOut(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return userBlockMapper.selectList(new LambdaQueryWrapper<UserBlock>()
                        .select(UserBlock::getBlockedId)
                        .eq(UserBlock::getBlockerId, userId)
                        .orderByDesc(UserBlock::getCreatedAt)
                        .orderByDesc(UserBlock::getId))
                .stream()
                .map(UserBlock::getBlockedId)
                .toList();
    }

    /**
     * 拉黑我的用户 ID（按拉黑时间倒序）。
     *
     * <p>多取一条用于判断是否超过 {@link BlockCache#MAX_IN_CACHE}；超过时由缓存层截断。
     */
    @Transactional(readOnly = false)
    public List<Long> queryIn(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return userBlockMapper.selectList(new LambdaQueryWrapper<UserBlock>()
                        .select(UserBlock::getBlockerId)
                        .eq(UserBlock::getBlockedId, userId)
                        .orderByDesc(UserBlock::getCreatedAt)
                        .orderByDesc(UserBlock::getId)
                        .last("LIMIT " + (BlockCache.MAX_IN_CACHE + 1)))
                .stream()
                .map(UserBlock::getBlockerId)
                .toList();
    }

    /** 单次批量查询（最多 {@code MAX_PAIRS_PER_QUERY} 对）；返回的行数恒 ≤ 入参对数。 */
    @Transactional(readOnly = false)
    public Set<BlockPair> queryPairBatch(List<BlockPair> batch) {
        if (batch == null || batch.isEmpty()) {
            return Set.of();
        }
        LambdaQueryWrapper<UserBlock> query = new LambdaQueryWrapper<UserBlock>()
                .select(UserBlock::getBlockerId, UserBlock::getBlockedId);
        query.and(or -> {
            for (BlockPair pair : batch) {
                or.or(nested -> nested.eq(UserBlock::getBlockerId, pair.blockerId())
                        .eq(UserBlock::getBlockedId, pair.blockedId()));
            }
        });
        Set<BlockPair> result = new LinkedHashSet<>();
        for (UserBlock row : userBlockMapper.selectList(query)) {
            result.add(new BlockPair(row.getBlockerId(), row.getBlockedId()));
        }
        return result;
    }
}
