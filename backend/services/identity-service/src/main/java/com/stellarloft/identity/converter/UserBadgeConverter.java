package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.vo.BadgeView;

/** 用户徽章 → 徽章墙视图（用户持有状态）。 */
public final class UserBadgeConverter {

    private UserBadgeConverter() {
    }

    public static BadgeView toView(Badge badge, UserBadge userBadge) {
        return BadgeConverter.toView(badge, userBadge);
    }
}
