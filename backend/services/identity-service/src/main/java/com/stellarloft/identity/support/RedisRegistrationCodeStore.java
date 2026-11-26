package com.stellarloft.identity.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Redis 实现的验证码存储：多实例共享，校验用 Lua 一次性完成「比对 + 失败累加 + 达上限作废」。
 *
 * <p>值格式为 {@code <codeHash>|<attempts>}，用竖线分隔而不是 JSON：
 * Lua 侧解析简单，且不需要额外序列化依赖。键是邮箱的 SHA-256，邮箱明文不进 Redis。
 *
 * <p>失败策略为 <b>fail-closed</b>：Redis 异常一律抛 {@code 500/50000}，
 * 既不放行也不伪装成「验证码错误」。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisRegistrationCodeStore implements RegistrationCodeStore {

    private static final String KEY_PREFIX = "register:code:";

    /**
     * 校验脚本：1 = 匹配，0 = 不存在 / 已过期，-1 = 不匹配（已累加失败次数）。
     *
     * <p>失败次数达到上限时直接 DEL；否则保留原 TTL 重写值，避免「猜错几次就续期」。
     */
    private static final RedisScript<Long> VERIFY_SCRIPT = script("""
            local key = KEYS[1]
            local expected = ARGV[1]
            local maxAttempts = tonumber(ARGV[2])
            local val = redis.call('GET', key)
            if not val then
              return 0
            end
            local sep = string.find(val, '|', 1, true)
            if not sep then
              redis.call('DEL', key)
              return 0
            end
            local hash = string.sub(val, 1, sep - 1)
            local attempts = tonumber(string.sub(val, sep + 1)) or 0
            if hash == expected then
              return 1
            end
            attempts = attempts + 1
            if attempts >= maxAttempts then
              redis.call('DEL', key)
            else
              local ttl = redis.call('PTTL', key)
              if ttl > 0 then
                redis.call('SET', key, hash .. '|' .. attempts, 'PX', ttl)
              else
                redis.call('DEL', key)
              end
            end
            return -1
            """);

    private final StringRedisTemplate redis;

    public RedisRegistrationCodeStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void save(String key, String codeHash, Duration ttl) {
        if (key == null || key.isBlank() || codeHash == null || codeHash.isBlank()) {
            throw new IllegalArgumentException("验证码存储参数不合法");
        }
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("验证码有效期不合法");
        }
        try {
            redis.opsForValue().set(KEY_PREFIX + key, codeHash + "|0", ttl);
        } catch (RuntimeException e) {
            log.warn("Redis 写入注册验证码失败: err={}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "验证码服务暂不可用，请稍后再试");
        }
    }

    @Override
    public VerifyOutcome verify(String key, String codeHash, int maxAttempts) {
        if (key == null || key.isBlank() || codeHash == null || codeHash.isBlank()) {
            return VerifyOutcome.MISSING;
        }
        try {
            Long result = redis.execute(VERIFY_SCRIPT, List.of(KEY_PREFIX + key),
                    codeHash, String.valueOf(Math.max(1, maxAttempts)));
            if (result == null) {
                // 管道 / 事务模式下可能拿不到返回值：按不可用处理，不能当成校验通过
                throw new BizException(ErrorCode.INTERNAL_ERROR, "验证码服务暂不可用，请稍后再试");
            }
            if (result == 1L) {
                return VerifyOutcome.MATCHED;
            }
            return result == -1L ? VerifyOutcome.MISMATCHED : VerifyOutcome.MISSING;
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Redis 校验注册验证码失败（fail-closed）: err={}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "验证码服务暂不可用，请稍后再试");
        }
    }

    @Override
    public void consume(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        try {
            redis.delete(KEY_PREFIX + key);
        } catch (RuntimeException e) {
            // 建号已成功，删码失败不影响结果：码本身有 TTL，且邮箱唯一键保证不会二次建号
            log.warn("Redis 删除注册验证码失败: err={}", e.getClass().getSimpleName());
        }
    }

    private static RedisScript<Long> script(String text) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(text);
        script.setResultType(Long.class);
        return script;
    }
}
