package com.stellarloft.identity.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.cache.JsonCache;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * 屏蔽关系读缓存（identity 内部）。
 *
 * <p>两个方向分开缓存：
 * <ul>
 *   <li>{@code cache:identity:block:out:{userId}}：我拉黑的用户 ID；</li>
 *   <li>{@code cache:identity:block:in:{userId}}：拉黑我的用户 ID。</li>
 * </ul>
 *
 * <p>空集合也会缓存（{@code []}），避免「没拉黑任何人」的高频回源；{@code in} 方向回源由
 * {@code BlockPrimaryReader} 多取一条判断是否超限，写入前截断到 {@link #MAX_IN_CACHE}，
 * 防止被大量用户拉黑的账号把单个缓存键撑爆。
 *
 * <p>回源 loader 必须走主库（见 {@code BlockPrimaryReader} 的 {@code readOnly = false}），
 * 否则 HTTP GET 在主从延迟窗口内会把从库旧值写回缓存。
 */
@Slf4j
@Component
public class BlockCache {

    /** 缓存 TTL（与用户画像缓存同口径，写操作后主动失效，TTL 只是兜底） */
    public static final Duration TTL = Duration.ofMinutes(10);

    /** {@code in} 方向单个缓存键最多保留的 ID 数 */
    public static final int MAX_IN_CACHE = 1000;

    private static final String OUT_KEY_PREFIX = "cache:identity:block:out:";
    private static final String IN_KEY_PREFIX = "cache:identity:block:in:";

    private final JsonCache cache;

    public BlockCache(JsonCache cache) {
        this.cache = cache;
    }

    /** 我拉黑的用户 ID；未命中时调用 loader（主库）并回填缓存 */
    public List<Long> out(Long userId, Function<Long, List<Long>> loader) {
        return cached(OUT_KEY_PREFIX + userId, userId, loader, Integer.MAX_VALUE);
    }

    /** 拉黑我的用户 ID；回源结果超过 {@link #MAX_IN_CACHE} 时截断后写入 */
    public List<Long> in(Long userId, Function<Long, List<Long>> loader) {
        return cached(IN_KEY_PREFIX + userId, userId, loader, MAX_IN_CACHE);
    }

    public void evictOut(Long userId) {
        if (userId != null) {
            cache.evict(OUT_KEY_PREFIX + userId);
        }
    }

    public void evictIn(Long userId) {
        if (userId != null) {
            cache.evict(IN_KEY_PREFIX + userId);
        }
    }

    /** 同时驱逐某用户的两个方向缓存 */
    public void evict(Long userId) {
        evictOut(userId);
        evictIn(userId);
    }

    /** 事务提交后驱逐某用户的两个方向缓存；无事务时立即执行 */
    public void evictAfterCommit(Long userId) {
        if (userId == null) {
            return;
        }
        afterCommit(() -> evict(userId));
    }

    /** 事务提交后批量驱逐多个用户的两个方向缓存（注销清理等批量场景只注册一次回调） */
    public void evictUsersAfterCommit(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        List<Long> distinct = new ArrayList<>(new LinkedHashSet<>(userIds));
        distinct.removeIf(id -> id == null);
        if (distinct.isEmpty()) {
            return;
        }
        afterCommit(() -> distinct.forEach(this::evict));
    }

    /** 事务提交后驱逐一对用户的两个方向缓存 */
    public void evictPairAfterCommit(Long firstUserId, Long secondUserId) {
        LinkedHashSet<Long> userIds = new LinkedHashSet<>();
        if (firstUserId != null) {
            userIds.add(firstUserId);
        }
        if (secondUserId != null) {
            userIds.add(secondUserId);
        }
        evictUsersAfterCommit(userIds);
        cache.bumpVersionAfterCommit("rec:feed");
    }

    private List<Long> cached(String key, Long userId, Function<Long, List<Long>> loader, int maxSize) {
        if (userId == null) {
            return List.of();
        }
        Optional<List<Long>> hit = cache.get(key, new TypeReference<List<Long>>() {
        });
        if (hit.isPresent()) {
            return hit.get();
        }
        List<Long> loaded = loader == null ? List.of() : loader.apply(userId);
        List<Long> normalized = normalize(loaded, maxSize);
        cache.put(key, normalized, TTL);
        return normalized;
    }

    private static List<Long> normalize(List<Long> ids, int maxSize) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<Long> distinct = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            distinct.add(id);
            if (distinct.size() >= maxSize) {
                break;
            }
        }
        return List.copyOf(distinct);
    }

    /**
     * 与 common-web 的 {@code CacheInvalidation} 同语义：事务内注册 afterCommit，无事务立即执行。
     * 该类是包级可见，identity 无法直接调用，因此在此保留一份最小实现。
     */
    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runSafely(action);
                }
            });
            return;
        }
        runSafely(action);
    }

    private static void runSafely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("屏蔽缓存失效执行失败，按 TTL 兜底: {}", e.toString());
        }
    }
}
