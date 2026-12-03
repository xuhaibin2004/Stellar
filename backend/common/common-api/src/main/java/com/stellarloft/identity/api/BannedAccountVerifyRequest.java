package com.stellarloft.identity.api;

/**
 * 封禁账号无登录态凭证核验请求（{@code POST /internal/users/verify-banned-credentials}）。
 *
 * <p>与 {@code AuthService.login} 同口径：account + password 核验，附带 clientIp / userAgent
 * 供限流与安全审计日志使用。核验通过且确为 {@code BANNED} 时才返回 {@link BannedAccountSnapshot}，
 * 不签发任何登录 JWT。
 */
public record BannedAccountVerifyRequest(
        String account,
        String password,
        String clientIp,
        String userAgent
) {
}
