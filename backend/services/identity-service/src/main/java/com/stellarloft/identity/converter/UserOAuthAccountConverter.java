package com.stellarloft.identity.converter;

import com.stellarloft.identity.client.GitHubOAuthClient.GitHubUserProfile;
import com.stellarloft.identity.domain.service.OAuthUsernameGenerator;
import com.stellarloft.identity.entity.UserOAuthAccount;
import com.stellarloft.identity.vo.OAuthBindingItem;

import java.time.LocalDateTime;
import java.util.List;

/**
 * {@link UserOAuthAccount} 的 Entity ↔ DTO ↔ VO 唯一转换入口（满足 ArchitectureGateTest）。
 */
public final class UserOAuthAccountConverter {

    private static final int MAX_USERNAME_LEN = 128;
    private static final int MAX_EMAIL_LEN = 128;

    private UserOAuthAccountConverter() {
    }

    public static OAuthBindingItem toBindingItem(UserOAuthAccount row) {
        return new OAuthBindingItem(
                row.getProvider(),
                row.getProviderUsername(),
                row.getProviderAvatarUrl(),
                row.getCreatedAt());
    }

    public static List<OAuthBindingItem> toBindingItems(List<UserOAuthAccount> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream().map(UserOAuthAccountConverter::toBindingItem).toList();
    }

    public static UserOAuthAccount toEntity(Long userId, String provider,
                                            GitHubUserProfile profile, LocalDateTime now) {
        UserOAuthAccount row = new UserOAuthAccount();
        row.setUserId(userId);
        row.setProvider(provider);
        row.setProviderUserId(profile.providerUserId());
        row.setProviderUsername(truncate(profile.login(), MAX_USERNAME_LEN));
        row.setProviderEmail(truncate(profile.verifiedEmail(), MAX_EMAIL_LEN));
        row.setProviderAvatarUrl(OAuthUsernameGenerator.sanitizeAvatarUrl(profile.avatarUrl()));
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return row;
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
