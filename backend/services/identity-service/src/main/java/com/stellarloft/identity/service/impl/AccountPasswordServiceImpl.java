package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.dto.ChangePasswordRequest;
import com.stellarloft.identity.vo.ChangePasswordResponse;
import com.stellarloft.identity.dto.ForgotPasswordRequest;
import com.stellarloft.identity.vo.ForgotPasswordResponse;
import com.stellarloft.identity.vo.ResetInfoResponse;
import com.stellarloft.identity.dto.ResetPasswordRequest;
import com.stellarloft.identity.dto.SetPasswordRequest;
import com.stellarloft.identity.vo.ResetPasswordResponse;
import com.stellarloft.identity.vo.SetPasswordResponse;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.service.AccountPasswordService;
import com.stellarloft.identity.service.AccountTokenService;
import com.stellarloft.identity.service.AccountTokenService.IssuedToken;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.outbox.AfterCommitExecutor;
import com.stellarloft.common.util.MailMask;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.MailClientProperties;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.service.UserTokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * 找回 / 修改密码实现。防枚举：forgot 恒 accepted=true；
 * 日志只记 userId / tokenId，不打印明文 token、完整邮箱、密码。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountPasswordServiceImpl implements AccountPasswordService {

    /** 找回密码：IP 维度 10 次/小时（429）；邮箱维度 3 封/小时（静默） */
    public static final int FORGOT_IP_LIMIT = 10;
    public static final int FORGOT_EMAIL_LIMIT = 3;
    /** 重置密码：IP 维度 20 次/小时 */
    public static final int RESET_IP_LIMIT = 20;

    private final UserService userService;
    private final UserTokenService userTokenService;
    private final AccountTokenService tokenService;
    private final AccountMailClient accountMailClient;
    private final AccountRateLimiter accountRateLimiter;
    private final LoginRateLimiter loginRateLimiter;
    private final PasswordEncoder passwordEncoder;
    private final MailClientProperties properties;
    private final TransactionTemplate transactionTemplate;

    @Override
    @Transactional
    public ForgotPasswordResponse forgot(ForgotPasswordRequest request, String ip) {
        String email = normalizeEmail(request.email());
        if (!accountRateLimiter.tryAcquire("forgot:" + ipOrDefault(ip), FORGOT_IP_LIMIT, Duration.ofHours(1))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        User user = userService.findByEmail(email).orElse(null);
        if (user == null || !User.STATUS_ACTIVE.equals(user.getStatus())) {
            // 防枚举：不存在 / 已禁用也返回 accepted=true，不建令牌、不发信
            return new ForgotPasswordResponse(true);
        }
        try {
            loginRateLimiter.tryAcquire("forgot-email:" + user.getId(), FORGOT_EMAIL_LIMIT, Duration.ofHours(1));
        } catch (BizException e) {
            if (e.getErrorCode() != ErrorCode.TOO_MANY_REQUESTS) {
                throw e;
            }
            log.info("找回密码邮箱频控: userId={}", user.getId());
            return new ForgotPasswordResponse(true);
        }
        IssuedToken token = tokenService.issue(user.getId(), AccountTokenPurpose.RESET_PASSWORD, null);
        String link = properties.getBaseUrl() + "/reset-password?token=" + token.rawToken();
        Long userId = user.getId();
        String recipientEmail = user.getEmail();
        AfterCommitExecutor.run("password-reset-mail",
                () -> accountMailClient.sendPasswordReset(userId, recipientEmail, token.tokenId(),
                        link, token.expiresAt()));
        log.info("重置密码令牌签发: userId={}, tokenId={}", user.getId(), token.tokenId());
        return new ForgotPasswordResponse(true);
    }

    @Override
    public ResetInfoResponse getResetInfo(String token) {
        if (!StringUtils.hasText(token)) {
            return new ResetInfoResponse(false, "NOT_FOUND", null, null);
        }
        AccountToken row = tokenService.findByRaw(token).orElse(null);
        if (row == null) {
            return new ResetInfoResponse(false, "NOT_FOUND", null, null);
        }
        if (row.getUsedAt() != null) {
            return new ResetInfoResponse(false, "USED", null, null);
        }
        if (!row.getExpiresAt().isAfter(LocalDateTime.now())) {
            return new ResetInfoResponse(false, "EXPIRED", null, null);
        }
        if (AccountTokenPurpose.parse(row.getPurpose()) != AccountTokenPurpose.RESET_PASSWORD) {
            return new ResetInfoResponse(false, "INVALID", null, null);
        }
        User user = userService.findById(row.getUserId()).orElse(null);
        if (user == null || !User.STATUS_ACTIVE.equals(user.getStatus())) {
            return new ResetInfoResponse(false, "INVALID", null, null);
        }
        return new ResetInfoResponse(true, null, MailMask.maskEmail(user.getEmail()), row.getExpiresAt());
    }

    @Override
    public ResetPasswordResponse reset(ResetPasswordRequest request, String ip) {
        if (!accountRateLimiter.tryAcquire("reset:" + ipOrDefault(ip), RESET_IP_LIMIT, Duration.ofHours(1))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        AccountToken row = tokenService.findByRaw(request.token())
                .orElseThrow(() -> new BizException(ErrorCode.INVALID_TOKEN));
        if (row.getUsedAt() != null || !row.getExpiresAt().isAfter(LocalDateTime.now())
                || AccountTokenPurpose.parse(row.getPurpose()) != AccountTokenPurpose.RESET_PASSWORD) {
            throw new BizException(ErrorCode.INVALID_TOKEN);
        }
        User user = userService.findById(row.getUserId())
                .orElseThrow(() -> new BizException(ErrorCode.INVALID_TOKEN));
        if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        if (StringUtils.hasText(user.getPasswordHash())
                && passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "新密码不能与当前密码相同");
        }
        String encoded = passwordEncoder.encode(request.newPassword());
        transactionTemplate.executeWithoutResult(status -> {
            if (!tokenService.consume(row.getId())) {
                throw new BizException(ErrorCode.INVALID_TOKEN);
            }
            userService.updatePasswordHash(user.getId(), encoded);
            userTokenService.revokeAllByUserId(user.getId());
            tokenService.invalidateUnused(user.getId(), AccountTokenPurpose.RESET_PASSWORD);
        });
        if (StringUtils.hasText(user.getEmail())) {
            AfterCommitExecutor.run("password-reset-notice",
                    () -> accountMailClient.sendPasswordChangedNotice(user.getId(), user.getEmail(), LocalDateTime.now()));
        }
        log.info("密码重置成功: userId={}", user.getId());
        return new ResetPasswordResponse(true, MailMask.maskEmail(user.getEmail()));
    }

    @Override
    public ChangePasswordResponse change(Long userId, ChangePasswordRequest request) {
        User user = requireUser(userId);
        if (!StringUtils.hasText(user.getPasswordHash())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号尚未设置密码，请先设置登录密码");
        }
        String rateKey = "password-change:" + userId;
        loginRateLimiter.tryAcquire(rateKey);
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.BAD_CREDENTIALS, "当前密码不正确");
        }
        loginRateLimiter.reset(rateKey);
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "新密码不能与当前密码相同");
        }
        String encoded = passwordEncoder.encode(request.newPassword());
        transactionTemplate.executeWithoutResult(status -> {
            userService.updatePasswordHash(userId, encoded);
            userTokenService.revokeAllByUserId(userId);
            // 改密后，之前发出的重置链接全部作废（避免旧邮件再次改密）
            tokenService.invalidateUnused(userId, AccountTokenPurpose.RESET_PASSWORD);
        });
        if (StringUtils.hasText(user.getEmail())) {
            AfterCommitExecutor.run("password-change-notice",
                    () -> accountMailClient.sendPasswordChangedNotice(userId, user.getEmail(), LocalDateTime.now()));
        }
        log.info("密码修改成功: userId={}", userId);
        return new ChangePasswordResponse(true, true);
    }

    @Override
    public SetPasswordResponse setInitialPassword(Long userId, SetPasswordRequest request) {
        userService.requireActiveUser(userId);
        User user = requireUser(userId);
        if (StringUtils.hasText(user.getPasswordHash())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号已设置密码，请使用修改密码功能");
        }
        String encoded = passwordEncoder.encode(request.newPassword());
        transactionTemplate.executeWithoutResult(status -> {
            if (!userService.setInitialPasswordHash(userId, encoded)) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号已设置密码，请使用修改密码功能");
            }
        });
        if (StringUtils.hasText(user.getEmail())) {
            AfterCommitExecutor.run("password-initial-notice",
                    () -> accountMailClient.sendPasswordChangedNotice(userId, user.getEmail(), LocalDateTime.now()));
        }
        log.info("无密码账号初始密码设置成功: userId={}", userId);
        return new SetPasswordResponse(true);
    }

    // ===== 内部 =====

    private User requireUser(Long userId) {
        return userService.findById(userId).orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND));
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** 空白 IP 归为 unknown，避免 key 变成 forgot:null */
    private static String ipOrDefault(String ip) {
        return StringUtils.hasText(ip) ? ip : "unknown";
    }
}
