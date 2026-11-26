package com.stellarloft.identity.service;

import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;

import java.time.LocalDateTime;
import java.util.Optional;

public interface AccountTokenService {

    /** 签发结果：明文只在这里出现一次 */
    record IssuedToken(String rawToken, Long tokenId, LocalDateTime expiresAt) {
    }

    /**
     * 签发新令牌：同一事务内先作废旧令牌、再插入新行。
     * newEmail 语义见 AccountToken#newEmail；RESET_PASSWORD 必须传 null。
     */
    IssuedToken issue(Long userId, AccountTokenPurpose purpose, String newEmail);

    /** 按明文查行（任何状态）；用于确认页判断 NOT_FOUND / USED / EXPIRED */
    Optional<AccountToken> findByRaw(String rawToken);

    /** 最近一条仍可用的令牌 */
    Optional<AccountToken> findLatestPending(Long userId, AccountTokenPurpose purpose);

    /** 条件消费；false = 已使用 / 已过期 / 被并发抢走 */
    boolean consume(Long tokenId);

    /** 作废该用户该用途的全部未用令牌 */
    void invalidateUnused(Long userId, AccountTokenPurpose purpose);
}
