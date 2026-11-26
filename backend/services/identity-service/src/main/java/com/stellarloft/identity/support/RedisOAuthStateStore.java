package com.stellarloft.identity.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Redis 实现的多实例 OAuth state 存储：各实例共享 state，消费采用 Lua 原子 GET+DEL（兼容 Redis 5/6/7）。
 *
 * <p>失败策略为 <b>fail-closed</b>：OAuth state 是防 CSRF 的安全凭证，Redis 不可用时绝不放行未校验状态。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisOAuthStateStore implements OAuthStateStore {

    private static final String KEY_PREFIX = "oauth:state:";

    private static final DefaultRedisScript<String> GET_AND_DELETE_SCRIPT = new DefaultRedisScript<>(
            "local val = redis.call('GET', KEYS[1]); "
                    + "if val then redis.call('DEL', KEYS[1]) end; "
                    + "return val",
            String.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisOAuthStateStore(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public void save(String state, OAuthStatePayload payload, Duration ttl) {
        if (!StringUtils.hasText(state) || payload == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("OAuth state 参数不合法");
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            redis.opsForValue().set(KEY_PREFIX + state, json, ttl);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化 OAuth state 失败", e);
        } catch (RuntimeException e) {
            log.warn("Redis 写入 OAuth state 失败: err={}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.OAUTH_PROVIDER_ERROR, "授权状态存储暂不可用，请稍后再试");
        }
    }

    @Override
    public Optional<OAuthStatePayload> consume(String state) {
        if (!StringUtils.hasText(state)) {
            return Optional.empty();
        }
        try {
            String json = redis.execute(GET_AND_DELETE_SCRIPT, List.of(KEY_PREFIX + state));
            if (!StringUtils.hasText(json)) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, OAuthStatePayload.class));
        } catch (JsonProcessingException e) {
            log.warn("反序列化 OAuth state 失败: err={}", e.getClass().getSimpleName());
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Redis 消费 OAuth state 失败（fail-closed）: err={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
