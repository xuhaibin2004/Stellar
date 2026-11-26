package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.map.AccountTokenMapper;
import com.stellarloft.identity.map.UserRecoveryCodeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 注销参与者（order=20）：清理恢复码与未使用的账号安全令牌。
 */
@Component
@RequiredArgsConstructor
public class AccountTokenCleanupParticipant implements UserDeletionParticipant {

    private final UserRecoveryCodeMapper recoveryCodeMapper;
    private final AccountTokenMapper accountTokenMapper;

    @Override
    public int order() {
        return 20;
    }

    @Override
    public String name() {
        return "account-token-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        recoveryCodeMapper.deleteByUserId(userId);
        accountTokenMapper.delete(new LambdaQueryWrapper<AccountToken>()
                .eq(AccountToken::getUserId, userId)
                .isNull(AccountToken::getUsedAt));
    }
}