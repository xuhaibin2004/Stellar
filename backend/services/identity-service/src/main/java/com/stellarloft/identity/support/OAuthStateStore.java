package com.stellarloft.identity.support;

import java.time.Duration;
import java.util.Optional;

/**
 * OAuth 一次性防 CSRF state 存储：保存授权用途、绑定用户与 PKCE verifier，回调时原子消费。
 *
 * <p>两种实现：{@link InMemoryOAuthStateStore}（单机 / 无 Redis）与
 * {@link RedisOAuthStateStore}（多实例共享），由 {@code stellar.redis.enabled} 二选一。
 */
public interface OAuthStateStore {

    /** 写入一次性 state（带过期时间） */
    void save(String state, OAuthStatePayload payload, Duration ttl);

    /** 原子读取并删除 state；不存在或已过期返回空 */
    Optional<OAuthStatePayload> consume(String state);

    /** state 用途：防止 LOGIN 与 BIND 流程互相混用 */
    enum OAuthStatePurpose {
        LOGIN,
        BIND
    }

    /**
     * state 载荷。
     *
     * @param provider     平台标识（如 GITHUB）
     * @param purpose      用途（LOGIN / BIND）
     * @param bindUserId   BIND 流程发起人 userId；LOGIN 流程为 null
     * @param codeVerifier PKCE code_verifier（不外发给浏览器）
     */
    record OAuthStatePayload(
            String provider,
            OAuthStatePurpose purpose,
            Long bindUserId,
            String codeVerifier) {
    }
}
