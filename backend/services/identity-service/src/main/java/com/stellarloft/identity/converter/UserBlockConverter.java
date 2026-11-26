package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.vo.BlockedUserItem;

/** 屏蔽关系 + 被屏蔽用户 → 已屏蔽用户列表项。 */
public final class UserBlockConverter {

    private UserBlockConverter() {
    }

    public static BlockedUserItem toItem(UserBlock relation, User blockedUser) {
        if (blockedUser == null) {
            return null;
        }
        return new BlockedUserItem(
                blockedUser.getId(),
                blockedUser.getNickname(),
                blockedUser.getAvatarUrl(),
                blockedUser.getBio(),
                relation.getCreatedAt());
    }
}
