package com.stellarloft.common.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 带 JSON 编解码与 TTL 抖动的缓存门面。
 *
 * <p>三条纪律（报告 2.4.3 的缓存要求）：
 * <ol>
 *   <li><b>fail-open</b>：序列化 / 反序列化 / 连接异常一律记日志并当「未命中」，
 *       调用方回源查库，绝不因为缓存故障把请求打成 500；</li>
 *   <li><b>防雪崩</b>：写入时 TTL 加 ±10% 抖动，避免同一批键同时过期；</li>
 *   <li><b>防穿透</b>：调用方把空结果也交给本类缓存（TTL 由调用方给短值），
 *       本类不特殊处理 {@code null}——{@code null} 不入缓存，空集合照常序列化。</li>
 * </ol>
 *
 * <p>注意：全局 ObjectMapper 把 {@code Long} 序列化成字符串（雪花 ID 精度安全），
 * 反序列化时 Jackson 会把字符串再转回 {@code Long}，缓存往返是安全的。
 */
@Slf4j
public class JsonCache {

    /** TTL 抖动比例：实际 TTL ∈ [90%, 110%] × 声明 TTL */
    static final double JITTER_RATIO = 0.1d;

    /** 日志限流窗口：Redis 长时间不可用时每分钟只留一条 WARN */
    private static final long WARN_INTERVAL_MILLIS = 60_000L;

    /** 命名空间版本键前缀；版本值只用于让旧数据键自然失联，不删除旧键 */
    private static final String VERSION_KEY_PREFIX = "cache:version:";
    /** 版本键远长于任何数据键 TTL，过期后不会重新暴露历史数据 */
    private static final Duration VERSION_TTL = Duration.ofDays(30);

    private final ObjectMapper objectMapper;
    private final CacheStore store;
    private final AtomicLong lastWarnAt = new AtomicLong(0L);

    public JsonCache(ObjectMapper objectMapper, CacheStore store) {
        this.objectMapper = objectMapper;
        this.store = store;
    }

    /** 按具体类型读取；未命中 / 坏数据返回 {@link Optional#empty()} */
    public <T> Optional<T> get(String key, Class<T> type) {
        return read(key, objectMapper.getTypeFactory().constructType(type));
    }

    /** 按泛型类型读取（{@code List<X>} / {@code Map<Long, X>} 用这个重载） */
    public <T> Optional<T> get(String key, TypeReference<T> type) {
        return read(key, objectMapper.getTypeFactory().constructType(type));
    }

    /** 写入并加 TTL 抖动；value 为 {@code null} 时直接跳过（不缓存 null） */
    public void put(String key, Object value, Duration ttl) {
        if (key == null || value == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
        try {
            store.put(key, objectMapper.writeValueAsString(value), jitter(ttl));
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
            warn("缓存写入失败，忽略: key={}", key, e);
        }
    }

    /** 删除单个键；异常同样吞掉（删不掉最多多陈旧一个 TTL） */
    public void evict(String key) {
        if (key == null) {
            return;
        }
        try {
            store.evict(key);
        } catch (RuntimeException e) {
            warn("缓存删除失败，忽略: key={}", key, e);
        }
    }

    /**
     * 生成版本化缓存键：{@code namespace:v{uuid}:suffix}。
     *
     * <p>用命名空间版本替代按前缀扫描/删除：多实例、Redis Cluster 下都只操作单个键，
     * 不会出现 {@code SCAN/KEYS} 的全库开销或跨槽问题。版本键缺失时按 {@code 0} 处理。
     */
    public String versionedKey(String namespace, String suffix) {
        if (namespace == null || namespace.isBlank()) {
            throw new IllegalArgumentException("缓存命名空间不能为空");
        }
        String version = get(VERSION_KEY_PREFIX + namespace, String.class).orElse("0");
        return namespace + ":v" + version + ":" + (suffix == null ? "" : suffix);
    }

    /** 让某个命名空间下的所有旧键立即失联；旧键仍按原 TTL 自然过期。 */
    public void bumpVersion(String namespace) {
        if (namespace == null || namespace.isBlank()) {
            return;
        }
        put(VERSION_KEY_PREFIX + namespace, UUID.randomUUID().toString(), VERSION_TTL);
    }

    /** 事务提交后 bump 版本；无事务时立即执行。 */
    public void bumpVersionAfterCommit(String namespace) {
        if (namespace == null || namespace.isBlank()) {
            return;
        }
        CacheInvalidation.afterCommit(() -> bumpVersion(namespace));
    }

    private <T> Optional<T> read(String key, JavaType type) {
        if (key == null) {
            return Optional.empty();
        }
        try {
            Optional<String> raw = store.get(key);
            if (raw.isEmpty()) {
                return Optional.empty();
            }
            return Optional.ofNullable(objectMapper.readValue(raw.get(), type));
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
            // 坏数据（结构变更 / 手工写入）与连接失败都按未命中处理，并顺手清掉坏键
            warn("缓存读取失败，按未命中处理: key={}", key, e);
            evict(key);
            return Optional.empty();
        }
    }

    /** TTL 抖动：base × [0.9, 1.1]，最小 1ms（便于单测断言区间） */
    static Duration jitter(Duration base) {
        long millis = Math.max(1L, base.toMillis());
        double factor = 1.0d - JITTER_RATIO + ThreadLocalRandom.current().nextDouble() * 2 * JITTER_RATIO;
        return Duration.ofMillis(Math.max(1L, Math.round(millis * factor)));
    }

    private void warn(String message, String key, Exception error) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAt.compareAndSet(last, now)) {
            log.warn(message + "（err={}）", key, error.toString());
        } else {
            log.debug(message, key, error);
        }
    }
}
