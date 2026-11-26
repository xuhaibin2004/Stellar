package com.stellarloft.common.redis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 Redis ZSET 的滑动窗口计数器：多实例共享同一份计数。
 *
 * <p>「淘汰过期成员 → 判断是否达上限 → 记录本次」三步在服务端用 Lua 一次性执行，
 * 保证并发下不会出现「都读到 4，都写入」的越界（对应内存实现里 synchronized 的作用）。
 *
 * <p><b>降级</b>：Redis 不可用（连接失败 / 超时 / 脚本报错）时不抛异常，退化为进程内
 * 滑动窗口继续限流——宁可单机限流，也不要因为 Redis 抖动把全站请求变成 500。
 * 降级只打一条节流 WARN（每分钟最多一条），避免故障期间日志刷屏。
 */
public class RedisSlidingWindow {

    private static final Logger log = LoggerFactory.getLogger(RedisSlidingWindow.class);

    /**
     * 多 Key 联合限流 Lua：先全维度淘汰过期成员并判定是否均未达上限，
     * 全部通过后再原子写入 member 并刷新 TTL，避免部分桶被拒绝前污染。
     */
    private static final String TRY_ACQUIRE_ALL_LUA = """
            local now = tonumber(ARGV[1])
            local member = ARGV[2]
            for i = 1, #KEYS do
              local limit = tonumber(ARGV[1 + i * 2])
              local window = tonumber(ARGV[2 + i * 2])
              redis.call('ZREMRANGEBYSCORE', KEYS[i], '-inf', now - window)
              if limit <= 0 or redis.call('ZCARD', KEYS[i]) >= limit then
                return 0
              end
            end
            for i = 1, #KEYS do
              local window = tonumber(ARGV[2 + i * 2])
              redis.call('ZADD', KEYS[i], now, member)
              redis.call('PEXPIRE', KEYS[i], window)
            end
            return 1
            """;

    /** 淘汰窗口外成员 → 未达上限则记录并返回 1，否则返回 0 */
    private static final String TRY_ACQUIRE_LUA = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            local member = ARGV[4]
            redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
            if redis.call('ZCARD', key) < limit then
              redis.call('ZADD', key, now, member)
              redis.call('PEXPIRE', key, window)
              return 1
            end
            return 0
            """;

    /** 淘汰窗口外成员后返回窗口内数量 */
    private static final String COUNT_LUA = """
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)
            return redis.call('ZCARD', KEYS[1])
            """;

    /** 只记录一次命中（不做上限判断），并刷新 TTL */
    private static final String RECORD_LUA = """
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            redis.call('ZADD', KEYS[1], now, ARGV[3])
            redis.call('PEXPIRE', KEYS[1], window)
            return 1
            """;

    private static final RedisScript<Long> TRY_ACQUIRE_SCRIPT = script(TRY_ACQUIRE_LUA);
    private static final RedisScript<Long> TRY_ACQUIRE_ALL_SCRIPT = script(TRY_ACQUIRE_ALL_LUA);
    private static final RedisScript<Long> COUNT_SCRIPT = script(COUNT_LUA);
    private static final RedisScript<Long> RECORD_SCRIPT = script(RECORD_LUA);

    /** 降级日志的最小间隔（毫秒） */
    private static final long WARN_INTERVAL_MILLIS = 60_000L;

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final InMemorySlidingWindow local;
    private final AtomicLong lastWarnAt = new AtomicLong(0L);

    public RedisSlidingWindow(StringRedisTemplate redis) {
        this(redis, Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public RedisSlidingWindow(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
        this.local = new InMemorySlidingWindow(clock);
    }

    /** 联合限流单条规则定义 */
    public record LimitRule(String key, int limit, Duration window) {
        public LimitRule {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("限流 key 不能为空");
            }
            Objects.requireNonNull(window, "限流窗口不能为 null");
        }
    }

    /**
     * 多维度联合原子「检查 + 记录」：所有规则均未达上限时同时写入本次命中并返回 true；
     * 任一规则已达上限或 limit &lt;= 0 时返回 false，且不污染任何维度的计数。
     */
    public boolean tryAcquireAll(List<LimitRule> rules) {
        return tryAcquireAll(rules, null);
    }

    /**
     * 多维度联合原子「检查 + 记录」。
     *
     * <p>Redis Cluster 要求同一个 Lua 脚本访问的所有 key 位于同一 slot；多 Key
     * 必须显式提供 {@code hashTag}，否则直接拒绝，避免运行期 CROSSSLOT 后
     * 静默降级为单机内存限流。单 Key 不需要 tag。
     */
    public boolean tryAcquireAll(List<LimitRule> rules, String hashTag) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        if (rules.size() > 1 && (hashTag == null || hashTag.isBlank())) {
            throw new IllegalArgumentException("多 Key 限流必须指定 hashTag");
        }
        if (rules.size() == 1) {
            LimitRule rule = rules.get(0);
            String key = hashTag == null || hashTag.isBlank()
                    ? rule.key()
                    : tagKey(rule.key(), hashTag);
            return tryAcquire(key, rule.limit(), rule.window());
        }
        for (LimitRule rule : rules) {
            if (rule.limit() <= 0) {
                return false;
            }
        }
        long now = clock.millis();
        List<String> keys = new ArrayList<>(rules.size());
        List<LimitRule> taggedRules = new ArrayList<>(rules.size());
        String[] args = new String[2 + rules.size() * 2];
        args[0] = String.valueOf(now);
        args[1] = UUID.randomUUID().toString();
        for (int i = 0; i < rules.size(); i++) {
            LimitRule rule = rules.get(i);
            String key = tagKey(rule.key(), hashTag);
            keys.add(key);
            taggedRules.add(new LimitRule(key, rule.limit(), rule.window()));
            args[2 + i * 2] = String.valueOf(rule.limit());
            args[3 + i * 2] = String.valueOf(Math.max(1L, rule.window().toMillis()));
        }
        try {
            Long result = redis.execute(TRY_ACQUIRE_ALL_SCRIPT, keys, (Object[]) args);
            if (result == null) {
                return false;
            }
            return result == 1L;
        } catch (RuntimeException e) {
            warnOnce(e);
            List<InMemorySlidingWindow.LimitRule> localRules = taggedRules.stream()
                    .map(rule -> new InMemorySlidingWindow.LimitRule(
                            rule.key(), rule.limit(), rule.window()))
                    .toList();
            return local.tryAcquireAll(localRules);
        }
    }

    /**
     * 把业务 key 包装为 Redis Cluster hash tag key。
     *
     * <p>tag 中的花括号会被移除，避免提前截断 Redis 的 hash tag 解析。
     */
    public static String tagKey(String key, String hashTag) {
        if (hashTag == null || hashTag.isBlank()) {
            return key;
        }
        String tag = hashTag.replace("{", "").replace("}", "");
        if (tag.isBlank()) {
            tag = "rl";
        }
        return "{" + tag + "}" + key;
    }

    /**
     * 原子地「检查 + 记录」：窗口内已放行次数 &gt;= limit 时返回 false 且不记录。
     *
     * @param limit 上限，&lt;= 0 视为一律拒绝（与内存实现同口径）
     */
    public boolean tryAcquire(String key, int limit, Duration window) {
        if (limit <= 0) {
            return false;
        }
        long now = clock.millis();
        long windowMillis = Math.max(1L, window.toMillis());
        try {
            Long result = redis.execute(TRY_ACQUIRE_SCRIPT, Collections.singletonList(key),
                    String.valueOf(now), String.valueOf(windowMillis), String.valueOf(limit),
                    UUID.randomUUID().toString());
            if (result == null) {
                // 管道/事务模式下可能拿不到返回值；按未放行处理，宁可多限一次
                return false;
            }
            return result == 1L;
        } catch (RuntimeException e) {
            warnOnce(e);
            return local.tryAcquire(key, limit, window);
        }
    }

    /** 窗口内已记录次数（不记录本次） */
    public long count(String key, Duration window) {
        long now = clock.millis();
        long windowMillis = Math.max(1L, window.toMillis());
        try {
            Long result = redis.execute(COUNT_SCRIPT, Collections.singletonList(key),
                    String.valueOf(now), String.valueOf(windowMillis));
            return result == null ? 0L : result;
        } catch (RuntimeException e) {
            warnOnce(e);
            return local.count(key, window);
        }
    }

    /** 记录一次命中（用于「先校验、失败才计数」的场景） */
    public void record(String key, Duration window) {
        long now = clock.millis();
        long windowMillis = Math.max(1L, window.toMillis());
        try {
            redis.execute(RECORD_SCRIPT, Collections.singletonList(key),
                    String.valueOf(now), String.valueOf(windowMillis), UUID.randomUUID().toString());
        } catch (RuntimeException e) {
            warnOnce(e);
            local.record(key, window);
        }
    }

    /** 清空计数（如成功后清零账号维度尝试次数） */
    public void clear(String key) {
        try {
            redis.delete(key);
        } catch (RuntimeException e) {
            warnOnce(e);
        }
        local.clear(key);
    }

    private void warnOnce(RuntimeException e) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAt.compareAndSet(last, now)) {
            log.warn("Redis 限流不可用，降级为单机滑动窗口: {}", e.getMessage());
        }
    }

    private static RedisScript<Long> script(String text) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(text);
        script.setResultType(Long.class);
        return script;
    }
}
