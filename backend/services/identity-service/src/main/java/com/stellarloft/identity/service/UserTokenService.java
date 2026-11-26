package com.stellarloft.identity.service;

import com.stellarloft.identity.entity.UserToken;

import java.util.List;
import java.util.Optional;

/**
 * 用户刷新令牌的持久层服务接口（供 auth 模块的 TokenService 调用）。
 */
public interface UserTokenService {

    String REASON_ROTATED = "ROTATED";
    String REASON_LOGOUT = "LOGOUT";
    String REASON_SESSION_REVOKED = "SESSION_REVOKED";
    String REASON_ALL = "ALL";

    void save(UserToken token);

    /** 按哈希查找“有效”的刷新令牌：未吊销且未过期 */
    Optional<UserToken> findValidByHash(String tokenHash);

    /** 按哈希查找令牌（不校验状态），供登出时判断具体原因 */
    Optional<UserToken> findByHash(String tokenHash);

    /**
     * 条件吊销：仅当 revoked_at 为空时写入吊销时间。
     *
     * @return 是否真正执行了吊销（false 表示已被并发请求抢先吊销）
     */
    boolean markRevoked(Long id);

    /**
     * 条件吊销并记录原因。
     *
     * @param reason {@link #REASON_ROTATED} / {@link #REASON_LOGOUT} / {@link #REASON_SESSION_REVOKED}
     * @return 是否真正执行了吊销（false 表示已被并发请求抢先吊销）
     */
    boolean markRevoked(Long id, String reason);

    /** 吊销该用户全部未吊销的刷新令牌；返回实际吊销行数（无行返回 0） */
    int revokeAllByUserId(Long userId);

    // ===== 以下为登录设备管理轮次新增（只增不改） =====

    /** 最近活跃的会话（未吊销、未过期），按 last_used_at / created_at 倒序，最多 limit 条 */
    List<UserToken> listActiveByUserId(Long userId, int limit);

    /** 按 ID + 用户查仍活跃的会话；不存在 / 已吊销 / 已过期 / 不属于该用户 → empty */
    Optional<UserToken> findActiveByIdAndUserId(Long id, Long userId);

    /**
     * 下线其他设备：吊销该用户所有未吊销、未过期的 token，
     * 但保留 device_id = currentDeviceId 的行；currentDeviceId 为空时吊销全部。
     */
    RevokeOthersResult revokeOthers(Long userId, String currentDeviceId);

    // ===== 以下为管理员账号安全轮次新增（只读，只增不改） =====

    /** 活跃会话数：revoked_at IS NULL 且 expires_at > now（与 listActiveByUserId 同口径，不限条数） */
    int countActiveByUserId(Long userId);

    /** 下线其他设备的结果：实际吊销行数 + 需要同步吊销 access token 的会话家族 ID */
    record RevokeOthersResult(int count, List<String> sessionIds) {
    }
}
