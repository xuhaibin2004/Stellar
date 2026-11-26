package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户徽章（t_user_badge）。只增不撤：计数下降 / 内容删除都不收回徽章（代表「曾经达成」）。
 *
 * <p>唯一键 uk_user_badge(user_id, badge_id) 是并发授予幂等的最后一道防线，
 * 应用层捕获 {@code DuplicateKeyException} 视为已拥有。
 */
@Getter
@Setter
@TableName("t_user_badge")
public class UserBadge {

    @TableId
    private Long id;

    /** 用户 ID */
    private Long userId;

    /** 徽章 ID（t_badge.id） */
    private Long badgeId;

    /** 授予时间 */
    private LocalDateTime awardedAt;
}