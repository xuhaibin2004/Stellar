package com.stellarloft.security.autoconfigure;

import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.SecurityProfiles;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;

/**
 * 非 dev 环境的 JWT 密钥守卫：拒绝「用仓库公开的 dev 默认密钥上生产」。
 *
 * <p>背景：{@code application-dev.yml} 的兜底 secret 写在源码里，任何人都能离线伪造
 * 任意用户（含 ADMIN）的合法 JWT。只要部署时漏配 profile 或漏设 {@code STELLAR_JWT_SECRET}，
 * 就会命中这个默认值。{@code JwtTokenProvider} 只校验长度，长度是够的，所以必须单独拦。
 *
 * <p>纪律：只比对常量与长度，<b>不打印密钥</b>；错误信息只提示该设哪个环境变量。
 */
@RequiredArgsConstructor
public class JwtSecretGuard implements InitializingBean {

    /**
     * 仓库内 {@code application-dev.yml} 的兜底 secret 字面量。
     * 与配置文件同步维护——两边不一致时本守卫会失效，所以测试里对该值做了断言。
     */
    public static final String DEV_DEFAULT_SECRET = "dev-only-secret-key-0123456789abcdef0123456789abcdef";

    /** HS256 最小密钥长度（与 {@code JwtTokenProvider} 一致） */
    private static final int MIN_SECRET_BYTES = 32;

    private final JwtProperties properties;
    private final Environment environment;

    @Override
    public void afterPropertiesSet() {
        if (SecurityProfiles.isDevOnly(environment)) {
            return;
        }
        String secret = properties.getSecret();
        if (!StringUtils.hasText(secret)) {
            throw new IllegalStateException(
                    "非 dev 环境必须配置 stellar.jwt.secret（环境变量 STELLAR_JWT_SECRET）");
        }
        if (DEV_DEFAULT_SECRET.equals(secret)) {
            throw new IllegalStateException(
                    "检测到使用源码公开的 dev 默认 JWT 密钥：请通过环境变量 STELLAR_JWT_SECRET 提供独立密钥");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "stellar.jwt.secret 长度不足 32 字节：请通过环境变量 STELLAR_JWT_SECRET 提供更长的密钥");
        }
    }
}
