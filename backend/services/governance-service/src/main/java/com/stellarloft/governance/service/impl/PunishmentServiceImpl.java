package com.stellarloft.governance.service.impl;

import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.PunishmentService;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 处罚编排实现。
 *
 * <p>远端 identity 处罚在事务外执行，本地审计走 PENDING→SUCCESS/FAILED 短事务；
 * 只在封禁与禁言时发通知。
 */
@Service
@RequiredArgsConstructor
public class PunishmentServiceImpl implements PunishmentService {

    private final UserFacade userService;
    private final ModerationAuditTemplate auditTemplate;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public AdminUserItem ban(Long operatorId, Long targetId, Integer days, String reason) {
        String detail = (days == null ? "永久封禁" : "封禁 " + days + " 天") + "：" + reason;
        AtomicReference<AdminUserItem> result = new AtomicReference<>();
        return auditTemplate.execute(operatorId, ModerationAction.USER_BAN, ReportTargetType.USER, targetId, detail,
                () -> {
                    AdminUserItem item = userService.ban(operatorId, targetId, days, reason);
                    result.set(item);
                    return item;
                },
                () -> eventPublisher.publishEvent(
                        new AccountPunishedEvent(targetId, operatorId, true,
                                result.get() == null ? null : result.get().bannedUntil(), reason)));
    }

    @Override
    public AdminUserItem unban(Long operatorId, Long targetId) {
        return auditTemplate.execute(operatorId, ModerationAction.USER_UNBAN, ReportTargetType.USER, targetId, "解封",
                () -> userService.unban(operatorId, targetId), null);
    }

    @Override
    public AdminUserItem mute(Long operatorId, Long targetId, int days, String reason) {
        String detail = "禁言 " + days + " 天：" + reason;
        AtomicReference<AdminUserItem> result = new AtomicReference<>();
        return auditTemplate.execute(operatorId, ModerationAction.USER_MUTE, ReportTargetType.USER, targetId, detail,
                () -> {
                    AdminUserItem item = userService.mute(operatorId, targetId, days, reason);
                    result.set(item);
                    return item;
                },
                () -> eventPublisher.publishEvent(
                        new AccountPunishedEvent(targetId, operatorId, false,
                                result.get() == null ? null : result.get().mutedUntil(), reason)));
    }

    @Override
    public AdminUserItem unmute(Long operatorId, Long targetId) {
        return auditTemplate.execute(operatorId, ModerationAction.USER_UNMUTE, ReportTargetType.USER, targetId,
                "解除禁言", () -> userService.unmute(operatorId, targetId), null);
    }

    @Override
    public AdminUserItem changeRole(Long operatorId, Long targetId, String role, String reason) {
        String oldRole = userService.roleOf(targetId);
        // 旧角色仅用于审计文案（先读后改的 TOCTOU 只影响文案不影响正确性）
        String detail = oldRole + " -> " + role + "：" + reason;
        return auditTemplate.execute(operatorId, ModerationAction.USER_ROLE_CHANGE, ReportTargetType.USER, targetId,
                detail, () -> userService.updateRole(operatorId, targetId, role), null);
    }

    @Override
    public AdminUserItem disableUser(Long operatorId, Long targetId, String reason) {
        String detail = "停用账号：" + reason;
        return auditTemplate.execute(operatorId, ModerationAction.USER_DISABLE, ReportTargetType.USER, targetId,
                detail, () -> userService.disableUser(operatorId, targetId, reason), null);
    }

    @Override
    public AdminUserItem enableUser(Long operatorId, Long targetId) {
        // 不发通知事件——与 unban 同口径（BANNED 严禁走此路径，409 由 identity 侧返回）
        return auditTemplate.execute(operatorId, ModerationAction.USER_ENABLE, ReportTargetType.USER, targetId,
                "启用账号", () -> userService.enableUser(operatorId, targetId), null);
    }

    @Override
    public AdminReputationAdjustResponse adjustReputation(Long operatorId, Long targetId, int delta, String reason) {
        String pendingDetail = "人工调分 delta=" + delta + "：" + reason;
        // applied=0（声望不足截断）时 detail 明确写「实际 applied=0」，满足审计可追溯；t_reputation_log 同步留痕
        return auditTemplate.execute(operatorId, ModerationAction.USER_REPUTATION_ADJUST, ReportTargetType.USER,
                targetId, pendingDetail,
                result -> "人工调分 nominal=" + delta + "（实际 applied=" + result.appliedDelta() + "）：" + reason,
                () -> userService.adjustReputationByAdmin(operatorId, targetId, delta, reason), null);
    }
}
