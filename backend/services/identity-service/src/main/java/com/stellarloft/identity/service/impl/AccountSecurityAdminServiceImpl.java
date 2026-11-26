package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.vo.AccountSecurityAdminViewResponse;
import com.stellarloft.identity.vo.AdminForceLogoutResponse;
import com.stellarloft.identity.vo.AdminRequiredToggleResponse;
import com.stellarloft.identity.vo.AdminResetTwoFactorResponse;
import com.stellarloft.identity.service.AccountSecurityAdminService;
import com.stellarloft.identity.map.UserRecoveryCodeMapper;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.outbox.AccountNoticeOutbox;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.identity.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 管理员账号安全实现：业务变更、审计（{@link AuditRecorder#record}，无独立事务加入调用方事务，
 * 写日志失败则动作回滚）与 SECURITY 邮件同事务编排。
 * 守卫顺序（三条写方法一致）：存在性 / 已注销（20004）→ 自操作（10001）→ 状态前置（20005）。
 * 日志只记 operatorId / userId / 计数与动作，不含 email / token / 密码（日志三不延续）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountSecurityAdminServiceImpl implements AccountSecurityAdminService {

    private final UserService userService;
    private final UserMapper userMapper;
    private final UserTokenService userTokenService;
    private final TwoFactorService twoFactorService;
    private final UserRecoveryCodeMapper recoveryCodeMapper;
    private final AuditRecorder moderationLogService;
    private final AccountNoticeOutbox accountNoticeOutbox;

    @Override
    public AccountSecurityAdminViewResponse view(Long userId) {
        User user = requireUser(userId);
        boolean totpEnabled = user.getTotpEnabledAt() != null && user.getTotpSecret() != null;
        return new AccountSecurityAdminViewResponse(
                user.getId(),
                totpEnabled,
                totpRequired(user),
                user.getTotpEnabledAt(),
                twoFactorService.countUnusedRecoveryCodes(userId),
                userTokenService.countActiveByUserId(userId),
                user.getEmailVerifiedAt() != null,
                user.getStatus());
    }

    @Override
    @Transactional
    public AdminResetTwoFactorResponse resetTwoFactor(Long operatorId, Long userId) {
        User user = requireTargetForUpdate(operatorId, userId);
        UserService.requireVerifiedEmail(user);
        boolean required = totpRequired(user);
        if (user.getTotpSecret() == null && user.getTotpEnabledAt() == null) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "两步验证无可重置");
        }
        // clearTotp 显式置 null 三列（种子 / 启用时间 / 最近时间步），deleteByUserId 物理删全部恢复码
        userService.clearTotp(userId);
        recoveryCodeMapper.deleteByUserId(userId);
        // 重置 2FA 后旧会话不再具备原安全等级：全量吊销，用户必须重新登录
        userTokenService.revokeAllByUserId(userId);
        moderationLogService.record(operatorId, ModerationAction.USER_2FA_RESET,
                ReportTargetType.USER, userId, "reset by admin");
        accountNoticeOutbox.append(userId, "TWO_FACTOR_RESET_BY_ADMIN", LocalDateTime.now());
        log.info("管理员重置两步验证: operatorId={}, userId={}, totpRequired={}",
                operatorId, userId, required);
        // 重置是清空不是解除强制：被强制的用户下次登录重新走注册闭环
        return new AdminResetTwoFactorResponse(true, required);
    }

    @Override
    @Transactional
    public AdminRequiredToggleResponse setRequired(Long operatorId, Long userId, boolean required) {
        User user = requireTargetForUpdate(operatorId, userId);
        boolean changed = totpRequired(user) != required;
        if (changed && required) {
            UserService.requireVerifiedEmail(user);
        }
        if (changed) {
            userService.updateTotpRequired(userId, required ? 1 : 0);
        }
        // 强制 2FA 生效时立即踢掉旧会话，避免既有 access/refresh 绕过注册闭环
        if (changed && required) {
            userTokenService.revokeAllByUserId(userId);
        }
        // 幂等重复也写审计（操作轨迹完整）；开启发 SECURITY 邮件，撤销与幂等重复不发（取舍 329 / 偏差 4）
        moderationLogService.record(operatorId,
                required ? ModerationAction.USER_2FA_REQUIRED : ModerationAction.USER_2FA_UNREQUIRED,
                ReportTargetType.USER, userId,
                "required=" + (required ? 1 : 0) + (changed ? "" : ", no change"));
        if (changed && required) {
            accountNoticeOutbox.append(userId, "TWO_FACTOR_REQUIRED_BY_ADMIN", LocalDateTime.now());
        }
        log.info("管理员设置强制两步验证: operatorId={}, userId={}, required={}, changed={}",
                operatorId, userId, required, changed);
        return new AdminRequiredToggleResponse(required, changed);
    }

    @Override
    @Transactional
    public AdminForceLogoutResponse forceLogout(Long operatorId, Long userId) {
        requireTargetForUpdate(operatorId, userId);
        int revoked = userTokenService.revokeAllByUserId(userId);
        moderationLogService.record(operatorId, ModerationAction.USER_FORCE_LOGOUT,
                ReportTargetType.USER, userId, "revoked=" + revoked);
        accountNoticeOutbox.append(userId, "FORCE_LOGOUT", LocalDateTime.now());
        log.info("管理员强制下线: operatorId={}, userId={}, revoked={}", operatorId, userId, revoked);
        return new AdminForceLogoutResponse(revoked);
    }

    // ===== 内部 =====

    /** 写方法守卫：存在性 / 已注销（20004，@TableLogic 过滤 deleted=1）→ 自操作（10001） */
    private User requireTargetForUpdate(Long operatorId, Long userId) {
        User user = Optional.ofNullable(userMapper.selectByIdForUpdate(userId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND));
        if (user.getId().equals(operatorId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能对自己执行账号安全操作");
        }
        return user;
    }

    private User requireUser(Long userId) {
        return userService.findById(userId).orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND));
    }

    private static boolean totpRequired(User user) {
        return user.getTotpRequired() != null && user.getTotpRequired() == 1;
    }
}
