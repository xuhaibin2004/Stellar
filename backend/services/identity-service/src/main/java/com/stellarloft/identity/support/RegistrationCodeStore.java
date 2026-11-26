package com.stellarloft.identity.support;

import java.time.Duration;

/**
 * 注册邮箱验证码的短期存储（账号创建之前的 10 分钟状态）。
 *
 * <p>刻意<b>不建表</b>：验证码生命周期短、无查询需求，与 {@link OAuthStateStore} 同类；
 * 两种实现由 {@code stellar.redis.enabled} 二选一：
 * {@link InMemoryRegistrationCodeStore}（单机 / 单测）与
 * {@link RedisRegistrationCodeStore}（多实例共享，Lua 原子校验）。
 *
 * <p>失败策略为 <b>fail-closed</b>：Redis 不可用时发码与校验都报错，
 * 绝不把「存储不可用」当成「验证码正确」，也不静默降级成「验证码错误」骗用户。
 */
public interface RegistrationCodeStore {

    /**
     * 写入 / 覆盖验证码（同一邮箱重发即覆盖，旧码立即失效）。
     *
     * @param key      邮箱摘要，见 {@code RegistrationCodes.key}
     * @param codeHash 邮箱 + 码的摘要，见 {@code RegistrationCodes.hash}
     * @param ttl      有效期
     */
    void save(String key, String codeHash, Duration ttl);

    /**
     * 原子校验：比对成功返回 {@link VerifyOutcome#MATCHED}（不删除、不累加失败次数）；
     * 比对失败累加一次失败次数，达到 {@code maxAttempts} 即删除该码。
     *
     * <p>成功时不删除是刻意的：用户名/邮箱冲突后用户可以用同一个正确码换参数重试，
     * 建号成功后再由调用方 {@link #consume(String)} 删除。
     */
    VerifyOutcome verify(String key, String codeHash, int maxAttempts);

    /** 建号成功后删除（幂等；不存在时静默返回） */
    void consume(String key);

    /** 校验结果：对外一律映射为同一个业务错误码，不区分「过期」与「码错」 */
    enum VerifyOutcome {
        MATCHED,
        MISMATCHED,
        MISSING
    }
}
