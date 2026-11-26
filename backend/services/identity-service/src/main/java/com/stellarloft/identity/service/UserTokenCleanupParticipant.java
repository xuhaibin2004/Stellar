package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.identity.map.UserTokenMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 注销参与者（order=30）：吊销并物理删除用户会话 refresh token。
 */
@Component
@RequiredArgsConstructor
public class UserTokenCleanupParticipant implements UserDeletionParticipant {

    private final UserTokenService userTokenService;
    private final UserTokenMapper userTokenMapper;

    @Override
    public int order() {
        return 30;
    }

    @Override
    public String name() {
        return "user-token-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        userTokenService.revokeAllByUserId(userId);
        userTokenMapper.delete(new LambdaQueryWrapper<UserToken>()
                .eq(UserToken::getUserId, userId));
    }
}