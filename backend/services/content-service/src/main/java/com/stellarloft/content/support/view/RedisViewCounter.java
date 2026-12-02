package com.stellarloft.content.support.view;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongFunction;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisViewCounter implements ViewCounter {

    private static final String INCREMENT_LUA = """
            local delta = redis.call('INCR', KEYS[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            redis.call('SADD', KEYS[2], ARGV[2])
            redis.call('PEXPIRE', KEYS[2], ARGV[1])
            return delta
            """;

    /**
     * 认领待回刷增量。
     *
     * <p>KEYS = [count, receipt, lease, dirty]；ARGV = [token, countTtlMs, dirtyMember, now, leaseUntil]。
     * 租约键存的是<b>到期时间戳</b>（{@code leaseUntil = now + leaseMs}），不是当前时间：
     * 只有这样才能用 {@code tonumber(lease) > now} 判断「租约仍在有效期内」并阻断并发抢占。
     */
    static final String CLAIM_LUA = """
            local raw = redis.call('GET', KEYS[1])
            local count = tonumber(raw) or 0
            local now = tonumber(ARGV[4])
            local leaseUntil = tonumber(ARGV[5])
            local receipt = redis.call('GET', KEYS[2])
            if not receipt then
              if count <= 0 then
                redis.call('DEL', KEYS[1], KEYS[3])
                redis.call('SREM', KEYS[4], ARGV[3])
                return ''
              end
              receipt = ARGV[1] .. '|' .. tostring(count)
              redis.call('SET', KEYS[2], receipt)
              redis.call('PEXPIRE', KEYS[2], ARGV[2])
              redis.call('SET', KEYS[3], string.format('%d', leaseUntil))
              redis.call('PEXPIRE', KEYS[3], string.format('%d', leaseUntil - now))
              return receipt
            end
            local separator = string.find(receipt, '|', 1, true)
            local delta = separator and tonumber(string.sub(receipt, separator + 1)) or 0
            if not separator or separator <= 0 or delta <= 0 then
              if count <= 0 then
                redis.call('DEL', KEYS[2], KEYS[3])
                redis.call('SREM', KEYS[4], ARGV[3])
                return ''
              end
              receipt = ARGV[1] .. '|' .. tostring(count)
              redis.call('SET', KEYS[2], receipt)
              redis.call('PEXPIRE', KEYS[2], ARGV[2])
              redis.call('SET', KEYS[3], string.format('%d', leaseUntil))
              redis.call('PEXPIRE', KEYS[3], string.format('%d', leaseUntil - now))
              return receipt
            end
            -- A valid receipt stays replayable even when its count key has expired.
            local lease = redis.call('GET', KEYS[3])
            if lease and tonumber(lease) > now then
              return ''
            end
            redis.call('SET', KEYS[3], string.format('%d', leaseUntil))
            redis.call('PEXPIRE', KEYS[3], string.format('%d', leaseUntil - now))
            redis.call('PEXPIRE', KEYS[2], ARGV[2])
            return receipt
            """;

    private static final String ACK_LUA = """
            local receipt = redis.call('GET', KEYS[2])
            if not receipt or string.sub(receipt, 1, string.len(ARGV[1]) + 1) ~= ARGV[1] .. '|' then
              return 0
            end
            local separator = string.find(receipt, '|', string.len(ARGV[1]) + 1, true)
            local delta = tonumber(string.sub(receipt, separator + 1)) or 0
            local remaining = redis.call('DECRBY', KEYS[1], delta)
            redis.call('DEL', KEYS[2], KEYS[3])
            if remaining <= 0 then
              redis.call('DEL', KEYS[1])
              redis.call('SREM', KEYS[4], ARGV[2])
              return 1
            end
            redis.call('PEXPIRE', KEYS[1], ARGV[3])
            redis.call('SADD', KEYS[4], ARGV[2])
            redis.call('PEXPIRE', KEYS[4], ARGV[3])
            return 1
            """;

    /**
     * 回刷成功前续租。
     *
     * <p>KEYS = [receipt, lease]；ARGV = [token, leaseUntil, leaseMs, countTtlMs]。
     * 必须同时校验 receipt 与 token：{@code KEYS[1]} 缺失或 token 不匹配一律拒绝，
     * 否则被其他实例接管的回执会被旧实例续租回来。
     */
    static final String RENEW_LUA = """
            local receipt = redis.call('GET', KEYS[1])
            if not receipt or string.sub(receipt, 1, string.len(ARGV[1]) + 1) ~= ARGV[1] .. '|' then
              return 0
            end
            redis.call('SET', KEYS[2], ARGV[2])
            redis.call('PEXPIRE', KEYS[2], ARGV[3])
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            return 1
            """;

    private static final String DISCARD_LUA = """
            redis.call('DEL', KEYS[1], KEYS[2], KEYS[3])
            redis.call('SREM', KEYS[4], ARGV[1])
            return 1
            """;

    private static final RedisScript<Long> INCREMENT_SCRIPT = script(INCREMENT_LUA, Long.class);
    private static final RedisScript<String> CLAIM_SCRIPT = script(CLAIM_LUA, String.class);
    private static final RedisScript<Long> ACK_SCRIPT = script(ACK_LUA, Long.class);
    private static final RedisScript<Long> RENEW_SCRIPT = script(RENEW_LUA, Long.class);
    private static final RedisScript<Long> DISCARD_SCRIPT = script(DISCARD_LUA, Long.class);

    /**
     * 同一实体的四个键（count / receipt / lease / dirty）。
     *
     * <p>四个键必须由 {@link ViewKeys} 的同一族方法生成，保证 hash tag 一致、
     * 多 Key Lua 脚本不会在 Redis Cluster 下报 {@code CROSSSLOT}；
     * 显式持有四个键工厂也避免了「靠字符串 replace 推导 receipt/lease」的隐蔽错位。
     */
    private record KeyFamily(String dirtyKey,
                             LongFunction<String> countKey,
                             LongFunction<String> receiptKey,
                             LongFunction<String> leaseKey) {

        /** 四个键的固定顺序：count → receipt → lease → dirty（与各脚本的 KEYS[1..4] 对齐） */
        List<String> keys(long id) {
            return List.of(countKey.apply(id), receiptKey.apply(id), leaseKey.apply(id), dirtyKey);
        }
    }

    private static final KeyFamily POST_KEYS = new KeyFamily(ViewKeys.DIRTY_POSTS,
            ViewKeys::postCountKey, ViewKeys::postReceiptKey, ViewKeys::postLeaseKey);
    private static final KeyFamily QUESTION_KEYS = new KeyFamily(ViewKeys.DIRTY_QUESTIONS,
            ViewKeys::questionCountKey, ViewKeys::questionReceiptKey, ViewKeys::questionLeaseKey);

    private final StringRedisTemplate redis;

    public RedisViewCounter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void incrementPost(long postId) {
        increment(postId, POST_KEYS);
    }

    @Override
    public void incrementQuestion(long questionId) {
        increment(questionId, QUESTION_KEYS);
    }

    private void increment(long id, KeyFamily family) {
        redis.execute(INCREMENT_SCRIPT, List.of(family.countKey().apply(id), family.dirtyKey()),
                Long.toString(ViewKeys.COUNT_TTL.toMillis()), Long.toString(id));
    }

    @Override
    public Map<Long, ViewCountDelta> claimPostCounts(int limit) {
        return claim(POST_KEYS, limit);
    }

    @Override
    public Map<Long, ViewCountDelta> claimQuestionCounts(int limit) {
        return claim(QUESTION_KEYS, limit);
    }

    private Map<Long, ViewCountDelta> claim(KeyFamily family, int limit) {
        String dirtyKey = family.dirtyKey();
        Set<String> members = redis.opsForSet().members(dirtyKey);
        if (members == null || members.isEmpty() || limit <= 0) {
            return Map.of();
        }
        Map<Long, ViewCountDelta> claimed = new HashMap<>();
        long now = System.currentTimeMillis();
        // 租约键必须写「到期时间」而不是「当前时间」，否则 CLAIM_LUA 的互斥判断永远不成立
        long leaseUntil = now + ViewKeys.VIEW_LEASE.toMillis();
        for (String member : members.stream().sorted().limit(limit).toList()) {
            Long id = parseId(member);
            if (id == null) {
                redis.opsForSet().remove(dirtyKey, member);
                continue;
            }
            String token = UUID.randomUUID().toString().replace("-", "");
            String value = redis.execute(CLAIM_SCRIPT, family.keys(id),
                    token, Long.toString(ViewKeys.COUNT_TTL.toMillis()), member,
                    Long.toString(now), Long.toString(leaseUntil));
            if (value == null || value.isEmpty()) {
                continue;
            }
            int separator = value.indexOf('|');
            if (separator <= 0) {
                continue;
            }
            try {
                claimed.put(id, new ViewCountDelta(id,
                        Long.parseLong(value.substring(separator + 1)), value.substring(0, separator)));
            } catch (NumberFormatException e) {
                log.warn("浏览 receipt 非法，等待下一轮重试: value={}", value);
            }
        }
        return claimed;
    }

    @Override
    public long pendingPostCount() {
        return pendingCount(ViewKeys.DIRTY_POSTS);
    }

    @Override
    public long pendingQuestionCount() {
        return pendingCount(ViewKeys.DIRTY_QUESTIONS);
    }

    private long pendingCount(String dirtyKey) {
        Long size = redis.opsForSet().size(dirtyKey);
        return size == null ? 0L : size;
    }

    @Override
    public boolean ackPost(String receiptToken, long postId) {
        return ack(receiptToken, postId, POST_KEYS);
    }

    @Override
    public boolean ackQuestion(String receiptToken, long questionId) {
        return ack(receiptToken, questionId, QUESTION_KEYS);
    }

    private boolean ack(String token, long id, KeyFamily family) {
        Long result = redis.execute(ACK_SCRIPT, family.keys(id),
                token, Long.toString(id), Long.toString(ViewKeys.COUNT_TTL.toMillis()));
        return result != null && result == 1L;
    }

    @Override
    public boolean renewPost(String receiptToken, long postId) {
        return renew(receiptToken, postId, POST_KEYS);
    }

    @Override
    public boolean renewQuestion(String receiptToken, long questionId) {
        return renew(receiptToken, questionId, QUESTION_KEYS);
    }

    /**
     * 续租：KEYS 必须是 {@code [receiptKey, leaseKey]} 两个键（与 {@link #RENEW_LUA} 的
     * {@code KEYS[1]} / {@code KEYS[2]} 严格对齐），ARGV 依次为
     * {@code [token, leaseUntil, leaseMs, countTtlMs]}。
     *
     * <p>只传 leaseKey 会让脚本里的 {@code GET KEYS[1]} 永远读不到 receipt，
     * 脚本恒返回 0，{@code ViewFlushJob} 会把所有待回刷增量当作「租约已失效」丢弃。
     */
    private boolean renew(String token, long id, KeyFamily family) {
        long now = System.currentTimeMillis();
        long leaseUntil = now + ViewKeys.VIEW_LEASE.toMillis();
        Long result = redis.execute(RENEW_SCRIPT,
                List.of(family.receiptKey().apply(id), family.leaseKey().apply(id)),
                token, Long.toString(leaseUntil), Long.toString(ViewKeys.VIEW_LEASE.toMillis()),
                Long.toString(ViewKeys.COUNT_TTL.toMillis()));
        return result != null && result == 1L;
    }

    @Override
    public void discardPost(long postId) {
        discard(postId, POST_KEYS);
    }

    @Override
    public void discardQuestion(long questionId) {
        discard(questionId, QUESTION_KEYS);
    }

    private void discard(long id, KeyFamily family) {
        redis.execute(DISCARD_SCRIPT, family.keys(id), Long.toString(id));
    }

    private static <T> RedisScript<T> script(String text, Class<T> type) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setScriptText(text);
        script.setResultType(type);
        return script;
    }

    private static Long parseId(String value) {
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            log.warn("浏览脏集合中存在非法 id，已清理: value={}", value);
            return null;
        }
    }
}
