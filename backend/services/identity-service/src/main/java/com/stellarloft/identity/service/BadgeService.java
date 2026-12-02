package com.stellarloft.identity.service;

import com.stellarloft.identity.dto.AdminBadgeSaveRequest;
import com.stellarloft.identity.dto.AdminBadgeUpdateRequest;
import com.stellarloft.identity.vo.BadgeAdminItem;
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
 * 实现只依赖 BadgeMapper / UserBadgeMapper / UserMapper / BlockService / AuditRecorder
 * （<b>禁止</b>依赖 UserService，避免与 UserServiceImpl → BadgeService 成环）。
 *
 * <p>后台 CRUD / 手颁回收（V48 起）只由 {@code AdminBadgeController}（仅 ADMIN）调用，
 * 审计经 {@code AuditRecorder} Outbox 同步落 {@code t_moderation_log}。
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

    /** 某用户的徽章墙（带查看者）：存在性校验优先，非本人查看时双向拉黑即 403 */
    List<BadgeView> listWithOwnership(Long userId, Long viewerId);

    /** 全部徽章定义（earned 恒 false 的徽章图鉴，游客 / 不传 userId 时用）；按 sort_order 升序 */
    List<BadgeView> listDefinitions();

    // ===== 身份与激励后台闭环轮次新增：后台 CRUD 与人工颁撤（仅 ADMIN，V48 起） =====

    /** 后台全部徽章定义（含停用）+ 持有人数（一次 GROUP BY，禁 N+1）；按 sort_order 升序 */
    List<BadgeAdminItem> listAllForAdmin();

    /** 新建自定义徽章（is_system 恒 0；code 全局占坑，冲突 → 409/20007） */
    BadgeAdminItem createBadge(Long operatorId, AdminBadgeSaveRequest request);

    /** 修改徽章（code 只读不可改；is_system=1 不允许停用） */
    BadgeAdminItem updateBadge(Long operatorId, Long badgeId, AdminBadgeUpdateRequest request);

    /** 删除徽章（is_system=1 → 409；已有持有者 → 409 并提示改为停用；无人持有才逻辑删） */
    void deleteBadge(Long operatorId, Long badgeId);

    /** 手动授予（幂等：已持有 granted=false 且不重复发事件；停用徽章 → 409/20005） */
    boolean grantManual(Long operatorId, Long userId, String badgeCode, String reason);

    /** 撤销误颁徽章；用户或徽章不存在 / 未持有 → 20004 */
    void revokeManual(Long operatorId, Long userId, String badgeCode, String reason);
}
