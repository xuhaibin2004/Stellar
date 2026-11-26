package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.map.AccountTokenMapper;
import com.stellarloft.identity.service.AccountTokenService;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.identity.domain.service.AccountTokens;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class AccountTokenServiceImpl implements AccountTokenService {

    private final AccountTokenMapper accountTokenMapper;

    @Override
    @Transactional
    public IssuedToken issue(Long userId, AccountTokenPurpose purpose, String newEmail) {
        LocalDateTime now = LocalDateTime.now();
        String rawToken = AccountTokens.newToken();
        // 先作废旧链接，再插新行：用户只需要最新一封邮件；同一事务，避免「旧废新没发」
        accountTokenMapper.invalidateUnused(userId, purpose.name(), now);

        AccountToken row = new AccountToken();
        row.setUserId(userId);
        row.setPurpose(purpose.name());
        row.setTokenHash(AccountTokens.sha256Hex(rawToken));
        row.setNewEmail(newEmail);
        row.setExpiresAt(purpose.expiresAt(now));
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        accountTokenMapper.insert(row);
        return new IssuedToken(rawToken, row.getId(), row.getExpiresAt());
    }

    @Override
    public Optional<AccountToken> findByRaw(String rawToken) {
        if (!StringUtils.hasText(rawToken)) {
            return Optional.empty();
        }
        return Optional.ofNullable(accountTokenMapper.selectOne(
                new LambdaQueryWrapper<AccountToken>()
                        .eq(AccountToken::getTokenHash, AccountTokens.sha256Hex(rawToken))));
    }

    @Override
    public Optional<AccountToken> findLatestPending(Long userId, AccountTokenPurpose purpose) {
        return Optional.ofNullable(accountTokenMapper.findLatestPending(
                userId, purpose.name(), LocalDateTime.now()));
    }

    @Override
    public boolean consume(Long tokenId) {
        return accountTokenMapper.consume(tokenId, LocalDateTime.now()) > 0;
    }

    @Override
    public void invalidateUnused(Long userId, AccountTokenPurpose purpose) {
        accountTokenMapper.invalidateUnused(userId, purpose.name(), LocalDateTime.now());
    }
}
