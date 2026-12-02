package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.vo.BadgeAdminItem;
import com.stellarloft.identity.vo.BadgeView;

import java.time.LocalDateTime;

/** 徽章定义 / 用户徽章 → 徽章墙视图；徽章定义 → 后台管理项。 */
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

    /** 徽章定义 → 后台管理项（holderCount 由一次 GROUP BY 组装，禁 N+1）。 */
    public static BadgeAdminItem toAdminItem(Badge badge, int holderCount) {
        return new BadgeAdminItem(
                badge.getId(),
                badge.getCode(),
                badge.getName(),
                badge.getDescription(),
                badge.getIcon(),
                badge.getSortOrder(),
                badge.getIsSystem() != null && badge.getIsSystem() == 1,
                badge.getIsActive() == null || badge.getIsActive() == 1,
                holderCount,
                badge.getCreatedAt(),
                badge.getUpdatedAt());
    }
}
