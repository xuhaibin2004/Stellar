package com.stellarloft.governance.service.impl;

import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.PunishmentService;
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
}
