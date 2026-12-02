package com.stellarloft.common.lexicon;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import com.stellarloft.moderation.api.SensitiveWordSyncSignal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Redis Pub/Sub 广播实现：向 {@link SensitiveWordConstants#REDIS_SYNC_CHANNEL} 发送版本号信号。
 *
 * <p><b>两个刻意的「不」</b>：
 * <ol>
 *   <li><b>不抛异常</b>。数据库事务已经提交，管理员的操作已经生效；此时广播失败若向上抛，
 *       接口会返回 500，管理员误以为操作失败而重复提交，反而制造重复数据。正确做法是
 *       吞掉异常 + 限频 WARN，让 30s 周期对账把其它实例追平（最终一致）。</li>
 *   <li><b>不发词条</b>。载荷是 {@link SensitiveWordSyncSignal}，只有 {@code version} /
 *       {@code publishedAt} / {@code reason} 三个分量。</li>
 * </ol>
 *
 * <p>注意 {@code JacksonConfig} 把 {@code long} 全局序列化成<b>字符串</b>
 * （雪花 ID 超过 JS 安全整数范围），所以实际载荷是 {@code {"version":"42",...}}。
 * 反序列化回 {@code long} 依赖 Jackson 默认的 String→number 强转，有一条专门的往返用例守着。
 */
@Slf4j
public class RedisSensitiveWordSyncPublisher implements SensitiveWordSyncPublisher {

    /** 同一条 WARN 的最小间隔，避免 Redis 长时间不可用时把日志刷爆 */
    static final long WARN_INTERVAL_MILLIS = 60_000L;

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final AtomicLong lastWarnAt = new AtomicLong(0L);

    public RedisSensitiveWordSyncPublisher(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publishReloadSignal(long version, String reason) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(SensitiveWordSyncSignal.now(version, reason));
        } catch (JsonProcessingException e) {
            // 序列化失败是我们的 bug（不是环境问题），但依然不能把管理员的写操作变成 500
            warnThrottled("词库广播序列化失败: " + e.getOriginalMessage());
            return;
        }
        try {
            redis.convertAndSend(SensitiveWordConstants.REDIS_SYNC_CHANNEL, payload);
            log.debug("词库广播已发送: version={}, reason={}", version, reason);
        } catch (RuntimeException e) {
            warnThrottled("Redis 词库广播不可用，其它实例将由周期对账追平: " + e.getMessage());
        }
    }

    private void warnThrottled(String detail) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAt.compareAndSet(last, now)) {
            log.warn("{}", detail);
        }
    }
}
