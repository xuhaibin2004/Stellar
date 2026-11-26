package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.vo.BadgeView;

import java.time.LocalDateTime;

/** 徽章定义 / 用户徽章 → 徽章墙视图。 */
public final class BadgeConverter {

    private BadgeConverter() {
    }

    public static BadgeView toView(Badge badge, UserBadge userBadge) {
        if (badge == null) {
            return null;
        }
        LocalDateTime earnedAt = userBadge == null ? null : userBadge.getAwardedAt();
        return new BadgeView(
                badge.getCode(),
                badge.getName(),
                badge.getDescription(),
                badge.getIcon(),
                userBadge != null,
                earnedAt);
    }

    public static BadgeView toView(Badge badge) {
        return toView(badge, null);
    }
}
