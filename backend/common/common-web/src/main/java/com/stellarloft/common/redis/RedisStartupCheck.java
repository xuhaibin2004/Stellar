package com.stellarloft.common.redis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 启动自检：PING 一次 Redis，把「已连接 / 不可用」写进启动日志。
 *
 * <p>只做可观测性，不改变启动结果——Redis 挂掉时服务仍应正常起来
 * （限流、吊销、SSE 各自降级），否则一个缓存中间件就能让整站无法部署。
 */
public class RedisStartupCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RedisStartupCheck.class);

    private final StringRedisTemplate redis;
    private final String host;
    private final String port;
    private final String database;

    public RedisStartupCheck(StringRedisTemplate redis, String host, String port, String database) {
        this.redis = redis;
        this.host = host;
        this.port = port;
        this.database = database;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            String pong = redis.execute((RedisCallback<String>) RedisConnection::ping);
            if (pong == null || pong.isBlank()) {
                log.warn("Redis PING 无响应: {}:{}/db{}；限流 / JWT 吊销 / SSE 广播将逐次降级为单机实现",
                        host, port, database);
            } else {
                log.info("Redis 已连接: {}:{}/db{}；限流共享 / JWT 即时吊销 / SSE 跨实例广播已启用",
                        host, port, database);
            }
        } catch (Exception e) {
            // 不打印完整堆栈：启动期日志只需要「连不上」这个事实与原因
            log.warn("Redis 不可用: {}:{}/db{}（{}）；限流 / JWT 吊销 / SSE 广播将逐次降级为单机实现",
                    host, port, database, e.getMessage());
        }
    }
}
