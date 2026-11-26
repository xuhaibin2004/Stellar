package com.stellarloft.mail.api;

import java.time.LocalDateTime;

/**
 * 内部接口 I7：注册邮箱验证码邮件请求。
 *
 * <p>与 I1 {@code AccountTokenMailRequest} 的关键差异：<b>此时账号尚未创建</b>，
 * 因此没有 {@code userId} 与 {@code tokenId}，去重只能靠调用方传入的 {@code dedupeKey}
 * （每次发码唯一，重发不会被去重键挡掉）。
 *
 * <p>本 record 位于零框架依赖的契约模块，不带 jakarta 校验注解；
 * 邮件服务的内部端点在方法体内显式校验 {@code toEmail} / {@code code} / {@code expiresAt}。
 */
public record RegistrationCodeMailRequest(
        String toEmail,
        String code,
        LocalDateTime expiresAt,
        String dedupeKey
) {
}
