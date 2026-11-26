package com.stellarloft.identity.service;

import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.map.UserOAuthAccountMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 注销参与者（order=35）：物理删除该用户的全部第三方 OAuth 绑定，立即释放唯一绑定键。
 */
@Component
@RequiredArgsConstructor
public class OAuthAccountCleanupParticipant implements UserDeletionParticipant {

    private final UserOAuthAccountMapper oauthAccountMapper;

    @Override
    public int order() {
        return 35;
    }

    @Override
    public String name() {
        return "oauth-account-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        oauthAccountMapper.deleteByUserId(userId);
    }
}
