package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.vo.RecoveryCodesResponse;
import com.stellarloft.identity.converter.UserRecoveryCodeConverter;
import com.stellarloft.identity.vo.TwoFactorDisableResponse;
import com.stellarloft.identity.vo.TwoFactorEnableResponse;
import com.stellarloft.identity.vo.TwoFactorSetupResponse;
import com.stellarloft.identity.api.TwoFactorStatus;
import com.stellarloft.identity.api.TwoFactorVerification;
import com.stellarloft.identity.entity.UserRecoveryCode;
import com.stellarloft.identity.map.UserRecoveryCodeMapper;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.domain.service.Base32;
import com.stellarloft.identity.domain.service.RecoveryCodes;
import com.stellarloft.identity.domain.service.TotpAlgorithm;
import com.stellarloft.identity.domain.service.TotpSecretCipher;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.outbox.AccountNoticeOutbox;
import com.stellarloft.identity.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import static com.stellarloft.identity.api.TwoFactorVerification.Outcome.INVALID;
import static com.stellarloft.identity.api.TwoFactorVerification.Outcome.RECOVERY_CODE;
import static com.stellarloft.identity.api.TwoFactorVerification.Outcome.TOTP;

/**
 * TOTP 两步验证实现。日志只记 userId / 数量 / 是否恢复码，
 * 禁止打印种子（明文 / 密文）、otpauthUri、验证码、恢复码明文 / 哈希。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TwoFactorServiceImpl implements TwoFactorService {

    static final int MAX_SETUP_PER_HOUR = 5;
    static final String ISSUER = "StellarLoft";

    private final UserService userService;
    private final UserMapper userMapper;
    private final UserRecoveryCodeMapper recoveryCodeMapper;
    private final TotpSecretCipher secretCipher;
    private final AccountNoticeOutbox accountNoticeOutbox;
    private final LoginRateLimiter loginRateLimiter;
    private final AccountRateLimiter accountRateLimiter;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transaction;

    @Override
    public TwoFactorStatus status(Long userId) {
        User user = requireUser(userId);
        boolean enabled = isEnabled(user);
        boolean pending = user.getTotpSecret() != null && user.getTotpEnabledAt() == null;
        int remaining = enabled ? recoveryCodeMapper.countUnused(userId) : 0;
        return new TwoFactorStatus(enabled, pending, user.getTotpEnabledAt(), remaining);
    }

    @Override
    public boolean isEnabled(Long userId) {
        return userService.findById(userId).map(this::isEnabled).orElse(false);
    }

    private boolean isEnabled(User user) {
        return user.getTotpEnabledAt() != null && user.getTotpSecret() != null;
    }

    @Override
    public int countUnusedRecoveryCodes(Long userId) {
        return isEnabled(userId) ? recoveryCodeMapper.countUnused(userId) : 0;
    }

    @Override
    @Transactional
    public TwoFactorSetupResponse setup(Long userId) {
        User user = requireUserForUpdate(userId);
        UserService.requireVerifiedEmail(user);
        if (isEnabled(user)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "两步验证已启用");
        }
        if (!accountRateLimiter.tryAcquire("2fa-setup:" + userId, MAX_SETUP_PER_HOUR, Duration.ofHours(1))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "设置操作过于频繁，请稍后再试");
        }
        byte[] secret = TotpAlgorithm.randomSecret();
        String base32 = Base32.encode(secret);
        userService.updateTotpSetup(userId, secretCipher.encrypt(base32));
        recoveryCodeMapper.deleteUnusedByUserId(userId);
        log.info("TOTP 待启用种子已生成: userId={}", userId);
        return new TwoFactorSetupResponse(
                base32,
                TotpAlgorithm.otpauthUri(ISSUER, user.getUsername(), base32),
                ISSUER,
                user.getUsername(),
                TotpAlgorithm.DIGITS,
                TotpAlgorithm.PERIOD_SECONDS,
                "SHA1");
    }

    @Override
    @Transactional
    public TwoFactorEnableResponse enable(Long userId, String code) {
        User user = requireUserForUpdate(userId);
        UserService.requireVerifiedEmail(user);
        if (isEnabled(user)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "两步验证已启用");
        }
        if (user.getTotpSecret() == null) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "请先开始设置两步验证");
        }
        Long step = verifyTotpOrFail(user, code);
        LocalDateTime now = LocalDateTime.now();
        if (!userService.markTotpEnabled(userId, now, step)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "两步验证已启用");
        }
        List<String> codes = RecoveryCodes.generate();
        insertRecoveryCodes(userId, codes);
        accountNoticeOutbox.append(userId, "TWO_FACTOR_ENABLED", now);
        log.info("两步验证已启用: userId={}, recoveryCodes={}", userId, codes.size());
        return new TwoFactorEnableResponse(true, now, codes, codes.size());
    }

    @Override
    public TwoFactorDisableResponse disable(Long userId, String password, String code) {
        User snapshot = requireUser(userId);
        requireEnabledAndVerified(snapshot);
        requireDisableAllowed(snapshot);
        checkPassword(snapshot, password);
        return transaction.execute(status -> {
            User user = requireUserForUpdate(userId);
            requireEnabledAndVerified(user);
            requireDisableAllowed(user);
            requireSamePassword(user, snapshot);
            verifySensitiveCode(user, code);
            userService.clearTotp(userId);
            recoveryCodeMapper.deleteByUserId(userId);
            accountNoticeOutbox.append(userId, "TWO_FACTOR_DISABLED", LocalDateTime.now());
            log.info("两步验证已关闭: userId={}", userId);
            return new TwoFactorDisableResponse(false);
        });
    }

    @Override
    public RecoveryCodesResponse regenerateRecoveryCodes(Long userId, String password, String code) {
        User snapshot = requireUser(userId);
        requireEnabledAndVerified(snapshot);
        checkPassword(snapshot, password);
        return transaction.execute(status -> {
            User user = requireUserForUpdate(userId);
            requireEnabledAndVerified(user);
            requireSamePassword(user, snapshot);
            verifySensitiveCode(user, code);
            List<String> codes = RecoveryCodes.generate();
            recoveryCodeMapper.deleteUnusedByUserId(userId);
            insertRecoveryCodes(userId, codes);
            accountNoticeOutbox.append(userId, "RECOVERY_CODES_REGENERATED", LocalDateTime.now());
            log.info("恢复码已重新生成: userId={}, count={}", userId, codes.size());
            return UserRecoveryCodeConverter.toResponse(codes);
        });
    }

    private void requireEnabledAndVerified(User user) {
        UserService.requireVerifiedEmail(user);
        if (!isEnabled(user)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "两步验证未启用");
        }
    }

    private void requireDisableAllowed(User user) {
        if (Integer.valueOf(1).equals(user.getTotpRequired())) {
            throw new BizException(ErrorCode.TWO_FACTOR_ENFORCED);
        }
    }

    private void requireSamePassword(User user, User snapshot) {
        if (!Objects.equals(user.getPasswordHash(), snapshot.getPasswordHash())) {
            throw new BizException(ErrorCode.BAD_CREDENTIALS, "当前密码不正确");
        }
    }

    @Override
    @Transactional
    public TwoFactorVerification verifyLogin(Long userId, String code) {
        User user = requireUserForUpdate(userId);
        if (!isEnabled(user)) {
            return new TwoFactorVerification(INVALID, 0);
        }
        String value = code == null ? "" : code.trim();
        if (value.matches("\\d{6}")) {
            Long step = TotpAlgorithm.verify(decryptSecret(user), value, Instant.now(), user.getTotpLastUsedStep());
            if (step == null || !userService.advanceTotpStep(userId, step)) {
                return new TwoFactorVerification(INVALID, 0);
            }
            return new TwoFactorVerification(TOTP, recoveryCodeMapper.countUnused(userId));
        }
        String normalized = RecoveryCodes.normalize(value);
        if (normalized == null) {
            return new TwoFactorVerification(INVALID, 0);
        }
        int consumed = recoveryCodeMapper.consume(userId, RecoveryCodes.hash(normalized), LocalDateTime.now());
        if (consumed == 0) {
            return new TwoFactorVerification(INVALID, 0);
        }
        return new TwoFactorVerification(RECOVERY_CODE, recoveryCodeMapper.countUnused(userId));
    }

    // ===== 内部 =====

    private Long verifyTotpOrFail(User user, String code) {
        String key = "2fa-code:" + user.getId();
        loginRateLimiter.tryAcquire(key);
        Long step = TotpAlgorithm.verify(decryptSecret(user), code, Instant.now(), user.getTotpLastUsedStep());
        if (step == null) {
            throw new BizException(ErrorCode.TWO_FACTOR_INVALID);
        }
        loginRateLimiter.reset(key);
        return step;
    }

    private void verifySensitiveCode(User user, String code) {
        String key = "2fa-code:" + user.getId();
        loginRateLimiter.tryAcquire(key);
        String value = code == null ? "" : code.trim();
        if (value.matches("\\d{6}")) {
            Long step = TotpAlgorithm.verify(decryptSecret(user), value, Instant.now(), user.getTotpLastUsedStep());
            if (step == null || !userService.advanceTotpStep(user.getId(), step)) {
                throw new BizException(ErrorCode.TWO_FACTOR_INVALID);
            }
        } else {
            String normalized = RecoveryCodes.normalize(value);
            if (normalized == null || recoveryCodeMapper.consume(user.getId(),
                    RecoveryCodes.hash(normalized), LocalDateTime.now()) == 0) {
                throw new BizException(ErrorCode.TWO_FACTOR_INVALID);
            }
        }
        loginRateLimiter.reset(key);
    }

    private void checkPassword(User user, String password) {
        if (!StringUtils.hasText(user.getPasswordHash())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号尚未设置密码，请先设置登录密码");
        }
        String key = "2fa-password:" + user.getId();
        loginRateLimiter.tryAcquire(key);
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new BizException(ErrorCode.BAD_CREDENTIALS, "当前密码不正确");
        }
        loginRateLimiter.reset(key);
    }

    private byte[] decryptSecret(User user) {
        try {
            return Base32.decode(secretCipher.decrypt(user.getTotpSecret()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.error("TOTP 种子解密失败: userId={}", user.getId());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "两步验证配置异常，请联系管理员");
        }
    }

    private void insertRecoveryCodes(Long userId, List<String> codes) {
        for (String code : codes) {
            UserRecoveryCode row = new UserRecoveryCode();
            row.setUserId(userId);
            row.setCodeHash(RecoveryCodes.hash(RecoveryCodes.normalize(code)));
            recoveryCodeMapper.insert(row);
        }
    }

    private User requireUser(Long userId) {
        return userService.findById(userId).orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND));
    }

    private User requireUserForUpdate(Long userId) {
        User user = userMapper.selectByIdForUpdate(userId);
        if (user == null) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return user;
    }
}
