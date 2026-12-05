package com.stellarloft.identity.api;

/**
 * 邮件域的用户目录投影（identity → mail 内部接口专用）。
 *
 * <p>mail-service 不再直查 {@code t_user}；发信 / 脱敏只需要这 4 个字段。
 * {@code deleted = true} 仅作为契约占位：已注销用户 identity 侧直接返回
 * {@code 404 / 20004}，由调用方转为 {@code Optional.empty()}，不会出现在正常响应里。
 */
public record MailUserProfile(
        Long userId,
        String username,
        String email,
        String nickname,
        boolean deleted
) {
}
