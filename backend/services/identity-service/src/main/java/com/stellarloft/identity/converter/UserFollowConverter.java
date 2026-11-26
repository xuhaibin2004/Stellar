package com.stellarloft.identity.converter;

import com.stellarloft.identity.api.UserCard;
import com.stellarloft.identity.vo.FollowUserResponse;

import java.time.LocalDateTime;

/** 用户卡片 + 关注时间 → 粉丝 / 关注列表项。 */
public final class UserFollowConverter {

    private UserFollowConverter() {
    }

    public static FollowUserResponse toResponse(UserCard card, LocalDateTime followedAt) {
        if (card == null) {
            return null;
        }
        return new FollowUserResponse(
                card.id(),
                card.username(),
                card.nickname(),
                card.avatarUrl(),
                card.bio(),
                followedAt);
    }
}
