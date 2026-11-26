package com.stellarloft.common.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 跨服务的「用户数据」读缓存：把 content / governance / notification 三处重复的
 * 「批量取作者摘要」逻辑收在一处，避免每个服务各写一份键与 TTL。
 *
 * <p>只缓存<b>读多写少</b>的画像数据；写操作后由调用方 {@link #evict(Long)} 主动失效，
 * 因此 TTL 只是兜底（最大陈旧时间 = TTL）。
 *
 * <p>批量接口的语义是「只对未命中的 id 回调 loader」——一次请求最多一次 RPC，
 * 这是 P1 要消除的 RPC 瓶颈的核心：命中率越高，远程调用越少。
 */
public class UserSnapshotCache {

    /** 作者摘要：列表组装的主力，写操作（改昵称/头像）后主动失效 */
    private static final Duration BRIEF_TTL = Duration.ofMinutes(10);
    /** 声望等级：只随声望变化，写操作后主动失效 */
    private static final Duration LEVEL_TTL = Duration.ofMinutes(10);
    /** 作者快照：注册天数每天变一次，TTL 取 5 分钟 */
    private static final Duration SNAPSHOT_TTL = Duration.ofMinutes(5);
    /** 关注列表：关注/取关后主动失效 */
    private static final Duration FOLLOWEES_TTL = Duration.ofMinutes(5);
    /** 用户名 → ID：@提醒解析用，新用户注册后最多 5 分钟不可 @ */
    private static final Duration USERNAMES_TTL = Duration.ofMinutes(5);

    private static final String BRIEF_KEY = "cache:user:brief:";
    private static final String LEVEL_KEY = "cache:user:level:";
    private static final String SNAPSHOT_KEY = "cache:user:snapshot:";
    private static final String FOLLOWEES_KEY = "cache:user:followees:";
    private static final String USERNAMES_NAMESPACE = "cache:user:names";

    private final JsonCache cache;

    public UserSnapshotCache(JsonCache cache) {
        this.cache = cache;
    }

    /**
     * 批量取作者摘要：命中缓存的直接返回，只把未命中的 id 交给 loader（一次 RPC）。
     *
     * <p>loader 返回的条目会写回缓存；loader 没返回的 id（用户已注销）本次不缓存，
     * 下次请求会再次回源——注销是低频事件，不值得为它引入空值标记。
     */
    public Map<Long, UserBrief> briefs(Collection<Long> ids,
                                       Function<Collection<Long>, Map<Long, UserBrief>> loader) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Set<Long> distinct = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) {
                distinct.add(id);
            }
        }
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, UserBrief> result = new HashMap<>(distinct.size());
        List<Long> missing = new ArrayList<>();
        for (Long id : distinct) {
            Optional<UserBrief> hit = cache.get(BRIEF_KEY + id, UserBrief.class);
            if (hit.isPresent()) {
                result.put(id, hit.get());
            } else {
                missing.add(id);
            }
        }
        if (missing.isEmpty()) {
            return result;
        }
        Map<Long, UserBrief> loaded = loader.apply(missing);
        if (loaded != null) {
            for (Map.Entry<Long, UserBrief> entry : loaded.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                result.put(entry.getKey(), entry.getValue());
                cache.put(BRIEF_KEY + entry.getKey(), entry.getValue(), BRIEF_TTL);
            }
        }
        return result;
    }

    /** 声望等级：枚举以名字入缓存（比序列化整个枚举更省且不受枚举字段变更影响） */
    public ReputationLevel level(Long userId, Function<Long, ReputationLevel> loader) {
        if (userId == null) {
            return loader.apply(null);
        }
        Optional<String> hit = cache.get(LEVEL_KEY + userId, String.class);
        if (hit.isPresent()) {
            try {
                return ReputationLevel.valueOf(hit.get());
            } catch (IllegalArgumentException ignored) {
                // 枚举被重命名 / 缓存被脏写：当未命中，回源覆盖
            }
        }
        ReputationLevel level = loader.apply(userId);
        if (level != null) {
            cache.put(LEVEL_KEY + userId, level.name(), LEVEL_TTL);
        }
        return level;
    }

    /** 作者快照（角色 / 注册天数 / 已发布内容数） */
    public AuthorSnapshot snapshot(Long userId, Function<Long, AuthorSnapshot> loader) {
        if (userId == null) {
            return loader.apply(null);
        }
        Optional<AuthorSnapshot> hit = cache.get(SNAPSHOT_KEY + userId, AuthorSnapshot.class);
        if (hit.isPresent()) {
            return hit.get();
        }
        AuthorSnapshot snapshot = loader.apply(userId);
        if (snapshot != null) {
            cache.put(SNAPSHOT_KEY + userId, snapshot, SNAPSHOT_TTL);
        }
        return snapshot;
    }

    /** 关注列表（关注流过滤用）；空列表也缓存，防止「没关注任何人」的高频回源 */
    public List<Long> followees(Long userId, Function<Long, List<Long>> loader) {
        if (userId == null) {
            return loader.apply(null);
        }
        Optional<List<Long>> hit = cache.get(FOLLOWEES_KEY + userId, new TypeReference<List<Long>>() {
        });
        if (hit.isPresent()) {
            return hit.get();
        }
        List<Long> followees = loader.apply(userId);
        if (followees == null) {
            followees = List.of();
        }
        cache.put(FOLLOWEES_KEY + userId, followees, FOLLOWEES_TTL);
        return followees;
    }

    /**
     * 批量用户名 → 存活用户 ID；键是「排序去重后的名字」的 SHA-256 摘要，避免超长键与
     * 32 位 {@link List#hashCode()} 碰撞（例如 {@code ["0n"]} 与 {@code ["20"]}）。
     */
    public Map<String, Long> activeUserIds(Collection<String> usernames,
                                           Function<Collection<String>, Map<String, Long>> loader) {
        if (usernames == null || usernames.isEmpty()) {
            return Map.of();
        }
        List<String> normalized = usernames.stream()
                .filter(Objects::nonNull)
                .map(name -> name.trim().toLowerCase())
                .filter(name -> !name.isEmpty())
                .distinct()
                .sorted()
                .toList();
        if (normalized.isEmpty()) {
            return Map.of();
        }
        String key = cache.versionedKey(USERNAMES_NAMESPACE,
                namesDigest(normalized) + ":" + normalized.size());
        Optional<Map<String, Long>> hit = cache.get(key, new TypeReference<Map<String, Long>>() {
        });
        if (hit.isPresent()) {
            return hit.get();
        }
        Map<String, Long> resolved = loader.apply(normalized);
        if (resolved == null) {
            resolved = Map.of();
        }
        cache.put(key, resolved, USERNAMES_TTL);
        return resolved;
    }

    /** 写操作后主动失效：作者改资料 / 声望变化 / 关注关系变化 / 封禁解封都调这里 */
    public void evict(Long userId) {
        if (userId == null) {
            return;
        }
        cache.evict(BRIEF_KEY + userId);
        cache.evict(LEVEL_KEY + userId);
        cache.evict(SNAPSHOT_KEY + userId);
        cache.evict(FOLLOWEES_KEY + userId);
    }

    /** 事务提交后驱逐用户画像缓存；无事务时立即执行。 */
    public void evictAfterCommit(Long userId) {
        if (userId == null) {
            return;
        }
        CacheInvalidation.afterCommit(() -> evict(userId));
    }

    /** 用户名索引是批量键，无法按单个用户枚举；用命名空间版本整体失效。 */
    public void evictUsernameIndex() {
        cache.bumpVersion(USERNAMES_NAMESPACE);
    }

    /** 事务提交后失效用户名索引；注册、注销、封禁/解封等状态变化调用。 */
    public void evictUsernameIndexAfterCommit() {
        cache.bumpVersionAfterCommit(USERNAMES_NAMESPACE);
    }

    private static String namesDigest(List<String> normalized) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String name : normalized) {
                digest.update(name.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            // JDK 必须提供 SHA-256；走到这里说明运行环境被破坏，直接失败而不是退化为弱哈希
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
