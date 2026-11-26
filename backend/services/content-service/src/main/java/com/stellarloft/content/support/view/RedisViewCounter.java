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

    static final String CLAIM_LUA = """
            local raw = redis.call('GET', KEYS[1])
            local count = tonumber(raw) or 0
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
              redis.call('SET', KEYS[3], ARGV[4])
              redis.call('PEXPIRE', KEYS[3], ARGV[5])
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
              redis.call('SET', KEYS[3], ARGV[4])
              redis.call('PEXPIRE', KEYS[3], ARGV[5])
              return receipt
            end
            -- A valid receipt stays replayable even when its count key has expired.
            local lease = redis.call('GET', KEYS[3])
            local now = tonumber(ARGV[4])
            if lease and tonumber(lease) > now then
              return ''
            end
            redis.call('SET', KEYS[3], ARGV[4])
            redis.call('PEXPIRE', KEYS[3], ARGV[5])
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

    private static final String RENEW_LUA = """
            local receipt = redis.call('GET', KEYS[1])
            if not receipt or string.sub(receipt, 1, string.len(ARGV[1]) + 1) ~= ARGV[1] .. '|' then
              return 0
            end
            redis.call('SET', KEYS[2], ARGV[2])
            redis.call('PEXPIRE', KEYS[2], ARGV[3])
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

    private final StringRedisTemplate redis;

    public RedisViewCounter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void incrementPost(long postId) {
        increment(postId, ViewKeys::postCountKey, ViewKeys.DIRTY_POSTS);
    }

    @Override
    public void incrementQuestion(long questionId) {
        increment(questionId, ViewKeys::questionCountKey, ViewKeys.DIRTY_QUESTIONS);
    }

    private void increment(long id, java.util.function.LongFunction<String> countKey, String dirtyKey) {
        redis.execute(INCREMENT_SCRIPT, List.of(countKey.apply(id), dirtyKey),
                Long.toString(ViewKeys.COUNT_TTL.toMillis()), Long.toString(id));
    }

    @Override
    public Map<Long, ViewCountDelta> claimPostCounts(int limit) {
        return claim(ViewKeys.DIRTY_POSTS, ViewKeys::postCountKey, limit);
    }

    @Override
    public Map<Long, ViewCountDelta> claimQuestionCounts(int limit) {
        return claim(ViewKeys.DIRTY_QUESTIONS, ViewKeys::questionCountKey, limit);
    }

    private Map<Long, ViewCountDelta> claim(String dirtyKey,
                                            java.util.function.LongFunction<String> countKey,
                                            int limit) {
        Set<String> members = redis.opsForSet().members(dirtyKey);
        if (members == null || members.isEmpty() || limit <= 0) {
            return Map.of();
        }
        Map<Long, ViewCountDelta> claimed = new HashMap<>();
        long now = System.currentTimeMillis();
        for (String member : members.stream().sorted().limit(limit).toList()) {
            Long id = parseId(member);
            if (id == null) {
                redis.opsForSet().remove(dirtyKey, member);
                continue;
            }
            String token = UUID.randomUUID().toString().replace("-", "");
            String value = redis.execute(CLAIM_SCRIPT, keys(countKey.apply(id), dirtyKey),
                    token, Long.toString(ViewKeys.COUNT_TTL.toMillis()), member,
                    Long.toString(now), Long.toString(ViewKeys.VIEW_LEASE.toMillis()));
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
        return ack(receiptToken, postId, ViewKeys::postCountKey, ViewKeys.DIRTY_POSTS);
    }

    @Override
    public boolean ackQuestion(String receiptToken, long questionId) {
        return ack(receiptToken, questionId, ViewKeys::questionCountKey, ViewKeys.DIRTY_QUESTIONS);
    }

    private boolean ack(String token, long id,
                        java.util.function.LongFunction<String> countKey, String dirtyKey) {
        Long result = redis.execute(ACK_SCRIPT, keys(countKey.apply(id), dirtyKey),
                token, Long.toString(id), Long.toString(ViewKeys.COUNT_TTL.toMillis()));
        return result != null && result == 1L;
    }

    @Override
    public boolean renewPost(String receiptToken, long postId) {
        return renew(receiptToken, postId, ViewKeys::postLeaseKey);
    }

    @Override
    public boolean renewQuestion(String receiptToken, long questionId) {
        return renew(receiptToken, questionId, ViewKeys::questionLeaseKey);
    }

    private boolean renew(String token, long id, java.util.function.LongFunction<String> leaseKey) {
        long now = System.currentTimeMillis();
        Long result = redis.execute(RENEW_SCRIPT, List.of(leaseKey.apply(id)),
                token, Long.toString(now), Long.toString(ViewKeys.VIEW_LEASE.toMillis()));
        return result != null && result == 1L;
    }

    @Override
    public void discardPost(long postId) {
        discard(postId, ViewKeys::postCountKey, ViewKeys::postReceiptKey,
                ViewKeys::postLeaseKey, ViewKeys.DIRTY_POSTS);
    }

    @Override
    public void discardQuestion(long questionId) {
        discard(questionId, ViewKeys::questionCountKey, ViewKeys::questionReceiptKey,
                ViewKeys::questionLeaseKey, ViewKeys.DIRTY_QUESTIONS);
    }

    private void discard(long id, java.util.function.LongFunction<String> countKey,
                         java.util.function.LongFunction<String> receiptKey,
                         java.util.function.LongFunction<String> leaseKey, String dirtyKey) {
        redis.execute(DISCARD_SCRIPT, List.of(countKey.apply(id), receiptKey.apply(id),
                leaseKey.apply(id), dirtyKey), Long.toString(id));
    }

    private static List<String> keys(String countKey, String dirtyKey) {
        return List.of(countKey, countKey.replace(":count:", ":receipt:"),
                countKey.replace(":count:", ":lease:"), dirtyKey);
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
