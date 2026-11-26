package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.vo.AccountSecurityResponse;
import com.stellarloft.identity.dto.ChangeEmailRequest;
import com.stellarloft.identity.vo.EmailConfirmInfoResponse;
import com.stellarloft.identity.vo.EmailConfirmResponse;
import com.stellarloft.identity.vo.EmailVerificationResponse;
import com.stellarloft.identity.api.TwoFactorStatus;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.converter.AccountTokenConverter;
import com.stellarloft.identity.service.AccountSecurityService;
import com.stellarloft.identity.service.AccountTokenService;
import com.stellarloft.identity.service.OAuthService;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.service.AccountTokenService.IssuedToken;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.outbox.AfterCommitExecutor;
import com.stellarloft.common.util.MailMask;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.MailClientProperties;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 邮箱验证 / 换绑实现。日志只记 userId / tokenId / purpose，
 * 不打印明文 token、token_hash、完整邮箱、密码。
 */
@Slf4j
@Service
public class AccountSecurityServiceImpl implements AccountSecurityService {

    /** 同一用途每小时最多签发 5 个令牌（60 秒内只能 1 个） */
    public static final int MAX_TOKENS_PER_HOUR = 5;

    private final UserService userService;
    private final UserMapper userMapper;
    private final AccountTokenService tokenService;
    private final AccountMailClient accountMailClient;
    private final LoginRateLimiter loginRateLimiter;
    private final PasswordEncoder passwordEncoder;
    private final MailClientProperties properties;

    private final TwoFactorService twoFactorService;
    private final OAuthService oauthService;
    private final TransactionTemplate transactionTemplate;

    public AccountSecurityServiceImpl(UserService userService, UserMapper userMapper,
                                      AccountTokenService tokenService, AccountMailClient accountMailClient,
                                      LoginRateLimiter loginRateLimiter,
                                      PasswordEncoder passwordEncoder,
                                      MailClientProperties properties,
                                      TwoFactorService twoFactorService,
                                      OAuthService oauthService,
                                      TransactionTemplate transactionTemplate) {
        this.userService = userService;
        this.userMapper = userMapper;
        this.tokenService = tokenService;
        this.accountMailClient = accountMailClient;
        this.loginRateLimiter = loginRateLimiter;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.twoFactorService = twoFactorService;
        this.oauthService = oauthService;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public AccountSecurityResponse getSecurity(Long userId) {
        User user = requireUser(userId);
        Optional<AccountToken> pending = tokenService.findLatestPending(userId, AccountTokenPurpose.CHANGE_EMAIL);
        TwoFactorStatus twoFactor = twoFactorService.status(userId);
        return new AccountSecurityResponse(
                user.getEmail(),
                user.getEmailVerifiedAt() != null,
                user.getEmailVerifiedAt(),
                pending.map(token -> MailMask.maskEmail(token.getNewEmail())).orElse(null),
                pending.map(AccountToken::getExpiresAt).orElse(null),
                twoFactor.enabled(),
                twoFactor.enabledAt(),
                twoFactor.pending(),
                twoFactor.recoveryCodesRemaining(),
                StringUtils.hasText(user.getPasswordHash()),
                oauthService.listBindings(userId));
    }

    @Override
    @Transactional
    public EmailVerificationResponse requestEmailVerification(Long userId) {
        User user = requireUser(userId);
        if (!StringUtils.hasText(user.getEmail())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请先绑定邮箱");
        }
        if (user.getEmailVerifiedAt() != null) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "邮箱已验证");
        }
        ensureIssuanceAllowed(userId, AccountTokenPurpose.VERIFY_EMAIL, "验证邮件");
        IssuedToken token = tokenService.issue(userId, AccountTokenPurpose.VERIFY_EMAIL, user.getEmail());
        String link = properties.getBaseUrl() + "/account/confirm?token=" + token.rawToken();
        String email = user.getEmail();
        AfterCommitExecutor.run("email-verification-mail",
                () -> accountMailClient.sendEmailVerification(userId, email, token.tokenId(), link, token.expiresAt()));
        log.info("邮箱验证令牌签发: userId={}, tokenId={}", userId, token.tokenId());
        return new EmailVerificationResponse(true, token.expiresAt());
    }

    @Override
    public EmailVerificationResponse requestEmailChange(Long userId, ChangeEmailRequest request) {
        User user = requireUser(userId);
        if (!StringUtils.hasText(user.getPasswordHash())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号尚未设置密码，请先设置登录密码");
        }
        String rateKey = "email-change:" + userId;
        loginRateLimiter.tryAcquire(rateKey);
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.BAD_CREDENTIALS, "当前密码不正确");
        }
        loginRateLimiter.reset(rateKey);

        String newEmail = normalizeEmail(request.newEmail());
        String currentEmail = user.getEmail() == null ? "" : user.getEmail();
        if (newEmail.equalsIgnoreCase(currentEmail)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "新邮箱不能与当前邮箱相同");
        }
        if (userService.existsEmail(newEmail)) {
            throw new BizException(ErrorCode.EMAIL_EXISTS);
        }

        IssuedToken token = transactionTemplate.execute(status -> {
            ensureIssuanceAllowed(userId, AccountTokenPurpose.CHANGE_EMAIL, "确认邮件");
            return tokenService.issue(userId, AccountTokenPurpose.CHANGE_EMAIL, newEmail);
        });
        String link = properties.getBaseUrl() + "/account/confirm?token=" + token.rawToken();
        AfterCommitExecutor.run("email-change-confirm-mail",
                () -> accountMailClient.sendEmailChangeConfirmation(userId, newEmail, token.tokenId(),
                        link, token.expiresAt()));
        log.info("换绑邮箱令牌签发: userId={}, tokenId={}", userId, token.tokenId());
        return new EmailVerificationResponse(true, token.expiresAt());
    }

    @Override
    public EmailConfirmInfoResponse getEmailConfirm(String token) {
        if (!StringUtils.hasText(token)) {
            return AccountTokenConverter.invalid("NOT_FOUND");
        }
        AccountToken row = tokenService.findByRaw(token).orElse(null);
        if (row == null) {
            return AccountTokenConverter.invalid("NOT_FOUND");
        }
        if (row.getUsedAt() != null) {
            return AccountTokenConverter.invalid("USED");
        }
        if (!row.getExpiresAt().isAfter(LocalDateTime.now())) {
            return AccountTokenConverter.invalid("EXPIRED");
        }
        AccountTokenPurpose purpose = AccountTokenPurpose.parse(row.getPurpose());
        if (purpose == null || purpose == AccountTokenPurpose.RESET_PASSWORD) {
            return AccountTokenConverter.invalid("INVALID");
        }
        User user = userService.findById(row.getUserId()).orElse(null);
        if (user == null || !User.STATUS_ACTIVE.equals(user.getStatus())) {
            return AccountTokenConverter.invalid("INVALID");
        }
        if (!StringUtils.hasText(row.getNewEmail())) {
            // VERIFY_EMAIL / CHANGE_EMAIL 都必须有 new_email；缺了说明行被改坏
            return AccountTokenConverter.invalid("INVALID");
        }
        if (purpose == AccountTokenPurpose.VERIFY_EMAIL && !row.getNewEmail().equals(user.getEmail())) {
            // 令牌签发后邮箱已被换掉：旧验证链接必须失效
            return AccountTokenConverter.invalid("INVALID");
        }
        return AccountTokenConverter.toConfirmInfo(row, purpose, MailMask.maskEmail(row.getNewEmail()));
    }

    @Override
    @Transactional
    public EmailConfirmResponse confirmEmail(String token) {
        if (!StringUtils.hasText(token)) {
            throw new BizException(ErrorCode.INVALID_TOKEN);
        }
        AccountToken row = tokenService.findByRaw(token).orElseThrow(() -> new BizException(ErrorCode.INVALID_TOKEN));
        AccountTokenPurpose purpose = AccountTokenPurpose.parse(row.getPurpose());
        if (purpose == null || purpose == AccountTokenPurpose.RESET_PASSWORD || row.getUsedAt() != null
                || !row.getExpiresAt().isAfter(LocalDateTime.now())) {
            throw new BizException(ErrorCode.INVALID_TOKEN);
        }
        User user = Optional.ofNullable(userMapper.selectByIdForUpdate(row.getUserId()))
                .orElseThrow(() -> new BizException(ErrorCode.INVALID_TOKEN));
        if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED);
        }
        if (!StringUtils.hasText(row.getNewEmail())) {
            throw new BizException(ErrorCode.INVALID_TOKEN);
        }
        if (purpose == AccountTokenPurpose.VERIFY_EMAIL && !row.getNewEmail().equals(user.getEmail())) {
            throw new BizException(ErrorCode.INVALID_TOKEN);
        }
        // 先消费：并发下只有一个请求能继续
        if (!tokenService.consume(row.getId())) {
            throw new BizException(ErrorCode.INVALID_TOKEN);
        }

        if (purpose == AccountTokenPurpose.VERIFY_EMAIL) {
            userService.markEmailVerified(user.getId(), LocalDateTime.now());
            tokenService.invalidateUnused(user.getId(), AccountTokenPurpose.VERIFY_EMAIL);
            log.info("邮箱验证成功: userId={}", user.getId());
            return new EmailConfirmResponse(purpose.name(), MailMask.maskEmail(user.getEmail()), false);
        }

        // CHANGE_EMAIL
        if (userService.existsEmail(row.getNewEmail())) {
            // 令牌已被消费：用户必须重新发起；这是「先消费再更新」的代价
            throw new BizException(ErrorCode.EMAIL_EXISTS);
        }
        String oldEmail = user.getEmail();
        try {
            userService.updateEmail(user.getId(), row.getNewEmail(), LocalDateTime.now());
        } catch (DuplicateKeyException e) {
            // existsEmail 查不到已逻辑删除的账号，但 uk_email 仍会拦住
            throw new BizException(ErrorCode.EMAIL_EXISTS);
        }
        // 第二十七轮：通过内部 RPC 门面通知 stellar-mail 清除该地址的历史硬退信抑制
        AfterCommitExecutor.run("email-change-clear-suppression",
                () -> accountMailClient.clearSuppressionByEmail(row.getNewEmail()));
        tokenService.invalidateUnused(user.getId(), AccountTokenPurpose.CHANGE_EMAIL);
        // 换绑后，旧邮箱之前发出的重置链接也必须失效
        tokenService.invalidateUnused(user.getId(), AccountTokenPurpose.RESET_PASSWORD);
        if (StringUtils.hasText(oldEmail) && !oldEmail.equalsIgnoreCase(row.getNewEmail())) {
            AfterCommitExecutor.run("email-changed-notice",
                    () -> accountMailClient.sendEmailChangedNotice(user.getId(), oldEmail,
                            row.getNewEmail(), LocalDateTime.now()));
        }
        log.info("邮箱换绑成功: userId={}", user.getId());
        return new EmailConfirmResponse(purpose.name(), MailMask.maskEmail(row.getNewEmail()), true);
    }

    // ===== 内部 =====

    private User requireUser(Long userId) {
        return userService.findById(userId).orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND));
    }

    /** 先校验业务状态再限流：已验证 / 无邮箱的用户不该因为限流看到 429 */
    private void ensureIssuanceAllowed(Long userId, AccountTokenPurpose purpose, String label) {
        String key = "account-token:" + purpose.name() + ":" + userId;
        try {
            loginRateLimiter.tryAcquireAll(List.of(
                    new LoginRateLimiter.Dimension(key + ":1m", 1, Duration.ofMinutes(1)),
                    new LoginRateLimiter.Dimension(key + ":1h", MAX_TOKENS_PER_HOUR, Duration.ofHours(1))
            ));
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.TOO_MANY_REQUESTS) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS, label + "发送过于频繁，请稍后再试");
            }
            throw e;
        }
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
