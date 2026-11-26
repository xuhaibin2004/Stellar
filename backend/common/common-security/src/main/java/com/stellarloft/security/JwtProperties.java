package com.stellarloft.security;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 配置项（stellar.jwt.*）。
 * secret 生产环境必须通过环境变量 STELLAR_JWT_SECRET 提供，启动时校验长度。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.jwt")
public class JwtProperties {

    /** HS256 签名密钥，要求 ≥32 字节 */
    private String secret;

    /** access token 有效期（分钟），默认 30 */
    private int accessTokenExpireMinutes = 30;

    /** refresh token 有效期（天），默认 14 */
    private int refreshTokenExpireDays = 14;

    /** 两步验证挑战令牌有效期（分钟），默认 5 */
    private int twoFactorChallengeMinutes = 5;
}
