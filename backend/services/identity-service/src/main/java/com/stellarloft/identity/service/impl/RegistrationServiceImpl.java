package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.RegistrationProperties;
import com.stellarloft.identity.domain.service.RegistrationCodes;
import com.stellarloft.identity.service.RegistrationService;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.support.RegistrationCodeStore;
import com.stellarloft.identity.vo.RegisterEmailCodeResponse;
import com.stellarloft.mail.api.MailEnqueueResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;

/**
 * 注册方式实现：手机号开关、邮箱验证码的发送与校验。
 *
 * <p>频控三桶（都走既有 {@link AccountRateLimiter}，与找回密码同口径）：
 * 同邮箱 60 秒冷却、同邮箱 5 次/小时、同 IP 20 次/小时。冷却放在最前面，
 * 因为它在窗口已满时不会记录，失败时也就不会额外吃掉小时桶的额度。
 *
 * <p>日志只记结果与原因，<b>绝不打印邮箱与验证码</b>（验证码等同于一次性凭证）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RegistrationServiceImpl implements RegistrationService {

    private static final String COOLDOWN_KEY_PREFIX = "register-code-cooldown:";
    private static final String EMAIL_KEY_PREFIX = "register-code-email:";
    private static final String IP_KEY_PREFIX = "register-code-ip:";

    private static final Duration HOUR = Duration.ofHours(1);

    private final RegistrationProperties properties;
    private final RegistrationCodeStore codeStore;
    private final UserService userService;
    private final AccountMailClient accountMailClient;
    private final AccountRateLimiter accountRateLimiter;

    @Override
    public RegisterEmailCodeResponse requestEmailCode(String email, String clientIp) {
        if (!properties.isEmailCodeRequired()) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "邮箱验证码注册暂未开启");
        }
        String normalized = normalizeEmail(email);
        if (userService.existsEmail(normalized)) {
            // 与提交注册同口径：不额外制造「发码才知道邮箱已占用」的额外枚举面
            throw new BizException(ErrorCode.EMAIL_EXISTS);
        }

        String emailKey = RegistrationCodes.key(normalized);
        if (!accountRateLimiter.tryAcquire(COOLDOWN_KEY_PREFIX + emailKey, 1, properties.getResendCooldown())) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "验证码发送过于频繁，请稍后再试");
        }
        if (!accountRateLimiter.tryAcquire(IP_KEY_PREFIX + ipOrDefault(clientIp),
                properties.getMaxCodesPerIp(), HOUR)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        if (!accountRateLimiter.tryAcquire(EMAIL_KEY_PREFIX + emailKey,
                properties.getMaxCodesPerEmail(), HOUR)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }

        String code = RegistrationCodes.newCode();
        Duration ttl = properties.getCodeTtl();
        LocalDateTime expiresAt = LocalDateTime.now().plus(ttl);
        // 先写码再发信：写失败直接 500；发信失败时残留的码会被下一次发送覆盖，不会造成误放行
        codeStore.save(emailKey, RegistrationCodes.hash(normalized, code), ttl);

        MailEnqueueResult result = accountMailClient.sendRegistrationCode(
                normalized, code, expiresAt, "register-code:" + UUID.randomUUID());
        if (result == null || !"QUEUED".equals(result.status())) {
            log.warn("注册验证码邮件未入队: status={}, reason={}",
                    result == null ? null : result.status(), result == null ? null : result.reason());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "验证码邮件发送失败，请稍后再试");
        }
        log.info("注册验证码已发送: ttlSeconds={}", ttl.toSeconds());
        return new RegisterEmailCodeResponse(true, ttl.toSeconds(),
                properties.getResendCooldown().toSeconds());
    }

    @Override
    public boolean assertRegistrationAllowed(String email, String phone, String emailCode) {
        if (!properties.isPhoneEnabled() && StringUtils.hasText(phone)) {
            // 明确报错而不是静默丢弃：否则用户会以为手机号已绑定成功
            throw new BizException(ErrorCode.VALIDATION_FAILED, "手机号注册已暂时关闭，请仅使用邮箱注册");
        }
        if (!properties.isEmailCodeRequired()) {
            return false;
        }
        if (!StringUtils.hasText(email)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请填写邮箱并获取验证码");
        }
        if (!StringUtils.hasText(emailCode)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请先获取邮箱验证码");
        }
        return true;
    }

    @Override
    public void verifyEmailCode(String email, String emailCode) {
        if (!properties.isEmailCodeRequired()) {
            return;
        }
        String normalized = normalizeEmail(email);
        if (!StringUtils.hasText(emailCode)) {
            throw new BizException(ErrorCode.REGISTER_CODE_INVALID);
        }
        RegistrationCodeStore.VerifyOutcome outcome = codeStore.verify(
                RegistrationCodes.key(normalized),
                RegistrationCodes.hash(normalized, emailCode.trim()),
                properties.getMaxVerifyAttempts());
        if (outcome != RegistrationCodeStore.VerifyOutcome.MATCHED) {
            log.info("注册验证码校验未通过: outcome={}", outcome);
            throw new BizException(ErrorCode.REGISTER_CODE_INVALID);
        }
    }

    @Override
    public void consumeEmailCode(String email) {
        if (!StringUtils.hasText(email)) {
            return;
        }
        try {
            codeStore.consume(RegistrationCodes.key(normalizeEmail(email)));
        } catch (RuntimeException e) {
            // 建号已成功，删码失败不影响结果：码本身有 TTL，邮箱唯一键也保证不会二次建号
            log.warn("删除注册验证码失败: err={}", e.getClass().getSimpleName());
        }
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static String ipOrDefault(String ip) {
        return StringUtils.hasText(ip) ? ip.trim() : "unknown";
    }
}
