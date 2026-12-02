package com.stellarloft.identity.vo;

import lombok.Getter;
import lombok.Setter;

/**
 * 徽章持有人数投影（{@code UserBadgeMapper.countHoldersByBadge} 的 GROUP BY 结果行）。
 * 仅作 MyBatis 映射载体，不外泄到接口响应。
 */
@Getter
@Setter
public class BadgeHolderCount {

    /** 徽章 ID（t_badge.id） */
    private Long badgeId;

    /** 持有该徽章的用户数 */
    private Long holders;
}
