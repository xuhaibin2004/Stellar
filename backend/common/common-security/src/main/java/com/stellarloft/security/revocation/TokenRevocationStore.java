package com.stellarloft.security.revocation;

import java.time.Duration;
import java.time.Instant;

/**
 * 令牌吊销状态存储：让「登出 / 改密 / 强制下线 / 注销」能立刻作废仍然有效的 access token。
 *
 * <p>access token 是无状态 JWT，签发后到过期前都自证有效，所以「即时失效」必须靠外部状态：
 * <ul>
 *   <li>{@code min_iat}：按用户记录「最小可信签发时间」，早于它的 token 一律作废——覆盖
 *       「该用户所有设备一起下线」的场景（改密、重置、强制下线、注销）。</li>
 *   <li>黑名单：按 {@code jti} 记录单个已登出的 token，TTL 等于其剩余有效期，过期即自动清理。</li>
 *   <li>会话黑名单：按 {@code sid} 记录被下线的登录设备，覆盖该设备已签发的全部 access token。</li>
 *   <li>挑战令牌单次消费：两步验证挑战令牌只能换一次 token，防止重放。</li>
 * </ul>
 *
 * <p>两种实现：{@link InMemoryTokenRevocationStore}（单机 / 无 Redis）与
 * {@code RedisTokenRevocationStore}（多实例共享），由 {@code stellar.redis.enabled} 二选一。
 */
public interface TokenRevocationStore {

    /**
     * 作废该用户在 {@code now} 之前签发的全部 access token。
     *
     * @param ttl 记录保留时长，应等于 access token 的有效期：更早的 token 此时已自然过期
     */
    void revokeAll(Long userId, Duration ttl);

    /** 该 token 的签发时间是否早于用户最近一次全量吊销（是则作废） */
    boolean isIssuedBeforeRevocation(Long userId, Instant issuedAt);

    /** 拉黑单个 token（登出），ttl 取该 token 的剩余有效期 */
    void blacklist(String jti, Duration ttl);

    /** 该 token 是否已被拉黑 */
    boolean isBlacklisted(String jti);

    /** 作废某个登录设备（会话家族）已签发的全部 access token */
    void revokeSession(String sessionId, Duration ttl);

    /** 该登录设备是否已被下线 */
    boolean isSessionRevoked(String sessionId);

    /**
     * 标记挑战令牌已消费（首次调用返回 true，重复调用返回 false）。
     * <b>fail-closed</b>：jti 缺失、TTL 非正或存储不可用时返回 false，
     * 宁可让 2FA 登录失败，也不允许挑战令牌被无限重放。
     */
    boolean markChallengeUsed(String jti, Duration ttl);
}
