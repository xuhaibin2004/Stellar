package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.AccountSecurityAdminViewResponse;
import com.stellarloft.identity.vo.AdminForceLogoutResponse;
import com.stellarloft.identity.vo.AdminRequiredToggleResponse;
import com.stellarloft.identity.vo.AdminResetTwoFactorResponse;

/**
 * 管理员账号安全视图（round-26 起，200–203）：查看用户 2FA 与会话状态 / 重置 2FA /
 * 强制开关 / 强制下线。审计行与业务变更同一事务（{@link com.stellarloft.governance.app.executor.ModerationLogService#record}）。
 *
 * <p>守卫顺序（三条写方法一致）：存在性 / 已注销（20004）→ 自操作（10001）→ 状态前置（20005）；
 * ADMIN 目标不做额外限制（端点已 ADMIN-only，管理员账号救援恰是本轮场景，取舍 330）。
 */
public interface AccountSecurityAdminService {

    /** 200 只读视图：2FA 启用态与启用时间 / 是否被强制 / 剩余恢复码 / 活跃会话数 / 邮箱验证态 / 账号状态 */
    AccountSecurityAdminViewResponse view(Long userId);

    /** 201 重置两步验证：清三列 + 删全部恢复码 + 审计 USER_2FA_RESET + SECURITY 邮件；不动强制标记 */
    AdminResetTwoFactorResponse resetTwoFactor(Long operatorId, Long userId);

    /** 202 强制开关：幂等（无变化 changed=false，审计仍写）；开启发 SECURITY 邮件，撤销不发（取舍 329） */
    AdminRequiredToggleResponse setRequired(Long operatorId, Long userId, boolean required);

    /** 203 强制下线：复用 revokeAllByUserId（改密 / 注销同款吊销语义），返回吊销条数（0 条合法） */
    AdminForceLogoutResponse forceLogout(Long operatorId, Long userId);
}
