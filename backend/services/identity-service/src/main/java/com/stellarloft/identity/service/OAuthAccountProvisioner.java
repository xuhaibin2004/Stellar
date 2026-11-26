package com.stellarloft.identity.service;

import com.stellarloft.identity.client.GitHubOAuthClient.GitHubUserProfile;
import com.stellarloft.identity.converter.UserOAuthAccountConverter;
import com.stellarloft.identity.domain.service.OAuthUsernameGenerator;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserOAuthAccount;
import com.stellarloft.identity.map.UserOAuthAccountMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 第三方 OAuth 首次自动建号事务编排器。
 *
 * <p>独立为单独 Spring Bean，确保调用方（{@code OAuthServiceImpl}）在遇到并发
 * {@code DuplicateKeyException} 时由独立新事务重试，避免同类自调用绕过代理或污染已回滚事务。
 */
@Component
@RequiredArgsConstructor
public class OAuthAccountProvisioner {

    private final UserService userService;
    private final UserOAuthAccountMapper oauthAccountMapper;

    /**
     * 在同一事务内创建无密码本地用户（{@code password_hash = ""}）与第三方绑定记录。
     */
    @Transactional
    public User provisionNewUser(String provider, GitHubUserProfile profile, String username) {
        LocalDateTime now = LocalDateTime.now();

        User user = new User();
        user.setUsername(username);
        if (StringUtils.hasText(profile.verifiedEmail())) {
            user.setEmail(profile.verifiedEmail());
            user.setEmailVerifiedAt(now);
        }
        user.setPhone(null);
        // 延续 V1/UserMapper 约定：空串表示尚未设置本地登录密码（不可密码登录，可后续通过 /api/account/password/set 设密）
        user.setPasswordHash("");
        user.setNickname(OAuthUsernameGenerator.normalizeNickname(profile.name(), profile.login(), username));
        user.setAvatarUrl(OAuthUsernameGenerator.sanitizeAvatarUrl(profile.avatarUrl()));
        user.setBio(OAuthUsernameGenerator.normalizeBio(profile.bio()));
        user.setRole(User.ROLE_USER);
        user.setStatus(User.STATUS_ACTIVE);
        userService.createUser(user);

        UserOAuthAccount binding = UserOAuthAccountConverter.toEntity(user.getId(), provider, profile, now);
        oauthAccountMapper.insert(binding);
        return user;
    }
}
