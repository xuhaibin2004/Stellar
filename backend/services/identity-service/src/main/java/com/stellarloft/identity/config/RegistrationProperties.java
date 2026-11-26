package com.stellarloft.identity.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 注册方式配置（{@code stellar.registration}）。
 *
 * <p>默认值即「当前期望行为」：手机号注册关闭、邮箱必须通过 6 位验证码、GitHub OAuth 免验证码。
 * 两个开关都可用于灰度与回滚：
 * <ul>
 *   <li>{@code phone-enabled=true} 恢复手机号注册；</li>
 *   <li>{@code email-code-required=false} 恢复「不验证邮箱即可注册」的旧行为。</li>
 * </ul>
 *
 * <p>配置错误必须早暴露：构造后校验（Spring 先无参构造再 setter 绑定），非法值直接启动失败，
 * 不允许静默降级成「验证码永不过期」或「不限次数」这类危险默认。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.registration")
public class RegistrationProperties {

    /** 手机号注册开关：false 时提交非空 phone 直接 400 */
    private boolean phoneEnabled = false;

    /** 邮箱验证码开关：false 时注册不要求 emailCode（回滚用），且发码端点返回 409 */
    private boolean emailCodeRequired = true;

    /** 验证码有效期（同时用于邮件正文里的失效时间） */
    private Duration codeTtl = Duration.ofMinutes(10);

    /** 同一邮箱两次发码的最小间隔 */
    private Duration resendCooldown = Duration.ofSeconds(60);

    /** 同一邮箱最多尝试校验多少次；达到即作废该码 */
    private int maxVerifyAttempts = 5;

    /** 同一邮箱每小时最多发多少封 */
    private int maxCodesPerEmail = 5;

    /** 同一 IP 每小时最多发多少封 */
    private int maxCodesPerIp = 20;

    @PostConstruct
    void validate() {
        if (codeTtl == null || codeTtl.isZero() || codeTtl.isNegative()) {
            throw new IllegalStateException("stellar.registration.code-ttl 必须为正数");
        }
        if (resendCooldown == null || resendCooldown.isNegative()) {
            throw new IllegalStateException("stellar.registration.resend-cooldown 不能为负数");
        }
        if (maxVerifyAttempts < 1) {
            throw new IllegalStateException("stellar.registration.max-verify-attempts 不能小于 1");
        }
        if (maxCodesPerEmail < 1) {
            throw new IllegalStateException("stellar.registration.max-codes-per-email 不能小于 1");
        }
        if (maxCodesPerIp < 1) {
            throw new IllegalStateException("stellar.registration.max-codes-per-ip 不能小于 1");
        }
    }
}
