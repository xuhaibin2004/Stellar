package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.BadgeView;

import java.util.List;
import com.stellarloft.identity.map.BadgeMapper;
import com.stellarloft.identity.map.UserBadgeMapper;
import com.stellarloft.identity.map.UserMapper;

/**
 * 徽章服务（user/badge 子包，与 user/follow 同构）。
 *
 * <p>门面约定：content / qa 等外部模块只依赖 {@code UserService.evaluateBadges / awardBadge}，
 * 不直接注入本接口；关注模块在 user 包内，可直接注入。
 * 实现只依赖 BadgeMapper / UserBadgeMapper / UserMapper（<b>禁止</b>依赖 UserService，
 * 避免与 UserServiceImpl → BadgeService 成环）。
 */
public interface BadgeService {

    /** 评估全部「用户自身计数类」徽章（幂等；并发撞唯一键按已拥有处理） */
    void evaluate(Long userId);

    /**
     * 授予指定徽章（幂等；已拥有返回 false 且不发事件）；未知 code → 忽略并告警日志。
     */
    boolean award(Long userId, String badgeCode);

    /** 某用户的徽章墙：全部定义 + 是否获得 + 获得时间，按 sort_order 升序；用户不存在 → 20004 */
    List<BadgeView> listWithOwnership(Long userId);

    /** 全部徽章定义（earned 恒 false 的徽章图鉴，游客 / 不传 userId 时用）；按 sort_order 升序 */
    List<BadgeView> listDefinitions();
}
