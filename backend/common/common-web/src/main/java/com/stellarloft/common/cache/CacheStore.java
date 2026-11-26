package com.stellarloft.common.cache;

import java.time.Duration;
import java.util.Optional;

/**
 * 键值缓存的最小抽象：只有「取 / 放 / 删 / 自增」四件事。
 *
 * <p>两套实现由 {@code stellar.redis.enabled} 二选一：
 * {@link RedisCacheStore}（多实例共享）与 {@link InMemoryCacheStore}（单机降级）。
 * 缓存的所有 JSON 编解码、TTL 抖动、异常吞掉都放在 {@link JsonCache}，
 * 本接口只负责「值是一段字符串」这一层，方便替换实现。
 */
public interface CacheStore {

    /** 命中返回值的字符串形式；未命中 / 已过期返回 {@link Optional#empty()} */
    Optional<String> get(String key);

    /** 写入并设置 TTL；ttl 非正数表示不缓存（等价于删除） */
    void put(String key, String value, Duration ttl);

    /** 删除单个键（不存在时幂等） */
    void evict(String key);

    /** 原子自增并返回自增后的值；键不存在时从 0 开始 */
    long increment(String key);
}
