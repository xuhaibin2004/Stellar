package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.RegisterEmailCodeResponse;

/**
 * 注册方式编排：手机号开关、邮箱验证码发送与校验、GitHub OAuth 的邮箱前置条件。
 *
 * <p>与 {@link AuthService} 的分工：本接口只负责「注册策略与验证码」，
 * 建号事务、唯一性冲突兜底、BCrypt 仍留在 {@code AuthService.register}，
 * 避免把注册主流程拆成两段事务。
 */
public interface RegistrationService {

    /**
     * 发送 6 位邮箱验证码。
     *
     * <p>顺序：策略开关 → 邮箱占用 → 频控（冷却 / 邮箱小时桶 / IP 小时桶）→ 写码 → 入队邮件。
     * 邮件入队失败直接抛 500，不返回「已发送」骗用户。
     */
    RegisterEmailCodeResponse requestEmailCode(String email, String clientIp);

    /**
     * 注册前置策略校验：手机号是否被关闭、邮箱是否必填、验证码是否已填。
     *
     * <p>只做「形状」校验，不校验码本身（见 {@link #verifyEmailCode}），
     * 这样手机号/邮箱缺失能先于验证码错误暴露给用户。
     *
     * @return {@code true} = 本次注册需要证明邮箱归属（验证码开关打开），
     *         调用方在验证码校验通过后应写入 {@code email_verified_at}；
     *         {@code false} = 回滚模式，邮箱未经验证
     */
    boolean assertRegistrationAllowed(String email, String phone, String emailCode);

    /**
     * 校验验证码；不正确 / 过期 / 尝试过多一律抛 {@code 20012}。
     *
     * <p>{@code stellar.registration.email-code-required=false} 时直接返回（回滚兼容）。
     */
    void verifyEmailCode(String email, String emailCode);

    /** 建号成功后删除验证码（best-effort，失败只告警） */
    void consumeEmailCode(String email);
}
