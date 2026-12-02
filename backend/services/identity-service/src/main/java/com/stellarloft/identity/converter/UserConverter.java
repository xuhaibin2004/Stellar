package com.stellarloft.identity.converter;

import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserCard;
import com.stellarloft.identity.api.UserRef;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.vo.LoginUserResponse;
import com.stellarloft.identity.vo.UserDetailResponse;
import com.stellarloft.identity.vo.UserProfileResponse;

import java.util.List;

/**
 * User 的 Entity ↔ DTO ↔ VO 转换。
 *
 * <p>敏感字段（passwordHash / totpSecret / 邮箱）只出现在本人视图，公开视图不暴露。
 */
public final class UserConverter {

    private UserConverter() {
    }

    public static UserDetailResponse toDetail(User user, List<String> techTags) {
        return new UserDetailResponse(user.getId(), user.getUsername(), user.getNickname(), user.getAvatarUrl(),
                user.getBio(), user.getRole(), user.getEmail(), user.getPhone(), user.getStatus(),
                techTags, user.getPostCount(), user.getAnswerCount(), user.getQuestionCount(),
                user.getLikeReceivedCount(), user.getFollowerCount(), user.getFollowingCount(),
                false, user.getCreatedAt());
    }

    public static UserProfileResponse toProfile(User user, List<String> techTags,
                                                boolean followed, boolean blocked) {
        ReputationLevel level = ReputationLevel.of(user.getReputation() == null ? 0 : user.getReputation());
        return new UserProfileResponse(user.getId(), user.getUsername(), user.getNickname(), user.getAvatarUrl(),
                user.getBio(), user.getRole(), techTags,
                user.getPostCount(), user.getAnswerCount(), user.getQuestionCount(), user.getLikeReceivedCount(),
                user.getFollowerCount(), user.getFollowingCount(), followed,
                user.getCreatedAt(),
                user.getReputation() == null ? 0 : user.getReputation(),
                level.level(), level.label(), level.nextMinReputation(),
                blocked);
    }

    /**
     * 发起方查看被自己拉黑用户时的脱敏壳页：仅保留身份与注册时间，所有动态数据置空。
     */
    public static UserProfileResponse toBlockedShellProfile(User user) {
        return new UserProfileResponse(user.getId(), user.getUsername(), user.getNickname(), user.getAvatarUrl(),
                null, user.getRole(), List.of(),
                null, null, null, null, null, null,
                false, user.getCreatedAt(),
                null, null, null, null,
                true);
    }

    public static LoginUserResponse toLogin(User user, List<String> techTags) {
        return new LoginUserResponse(user.getId(), user.getUsername(), user.getNickname(),
                user.getAvatarUrl(), user.getRole(), techTags);
    }

    public static UserBrief toBrief(User user) {
        return new UserBrief(user.getId(), user.getUsername(), user.getNickname(),
                user.getAvatarUrl(), user.getRole());
    }

    public static UserCard toCard(User user) {
        return new UserCard(user.getId(), user.getUsername(), user.getNickname(),
                user.getAvatarUrl(), user.getBio());
    }

    public static UserRef toRef(User user) {
        return new UserRef(user.getId(), user.getNickname(), user.getRole(), user.getStatus());
    }

    public static AdminUserItem toAdminItem(User user) {
        return new AdminUserItem(user.getId(), user.getUsername(), user.getNickname(), user.getRole(),
                user.getStatus(), user.getBannedUntil(), user.getMutedUntil(), user.getPunishReason(),
                user.getPostCount(), user.getQuestionCount(), user.getAnswerCount(), user.getCreatedAt());
    }
}
