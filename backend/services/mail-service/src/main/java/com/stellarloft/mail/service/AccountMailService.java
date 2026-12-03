package com.stellarloft.mail.service;

import com.stellarloft.mail.api.MailEnqueueResult;

import java.time.LocalDateTime;

/**
 * 事务性账号邮件：验证 / 换绑 / 换绑通知 / 重置密码 / 改密通知。
 *
 * <p>与 EmailNotificationService 的区别：
 * <ul>
 *   <li>不检查邮件偏好、不受每小时 10 封限制（验证与重置必须送达）；</li>
 *   <li>不写 notification_id、不生成退订链接；</li>
 *   <li>outbox 行 transactional=1，dispatcher 投递前不再复查偏好。</li>
 * </ul>
 *
 * <p>本接口只接收中性字段，不接收 AccountToken / AccountTokenPurpose，避免 mail → account 的反向依赖。
 */
public interface AccountMailService {

    /**
     * 注册邮箱验证码（I7）：此时账号尚未创建，因此没有 userId / tokenId，
     * outbox 行的 {@code user_id} 为 NULL，只能靠保留期清理回收。
     */
    MailEnqueueResult sendRegistrationCode(String toEmail, String code, LocalDateTime expiresAt, String dedupeKey);

    MailEnqueueResult sendEmailVerification(Long userId, String toEmail, Long tokenId,
                                            String link, LocalDateTime expiresAt, String dedupeKey);

    MailEnqueueResult sendEmailChangeConfirmation(Long userId, String newEmail, Long tokenId,
                                                  String link, LocalDateTime expiresAt, String dedupeKey);

    MailEnqueueResult sendEmailChangedNotice(Long userId, String oldEmail, String newEmail,
                                             LocalDateTime changedAt, String dedupeKey);

    MailEnqueueResult sendPasswordReset(Long userId, String toEmail, Long tokenId,
                                        String link, LocalDateTime expiresAt, String dedupeKey);

    MailEnqueueResult sendPasswordChangedNotice(Long userId, String toEmail, LocalDateTime changedAt,
                                                String dedupeKey);

    MailEnqueueResult sendTwoFactorEnabledNotice(Long userId, String toEmail, LocalDateTime enabledAt,
                                                 String dedupeKey);

    MailEnqueueResult sendTwoFactorDisabledNotice(Long userId, String toEmail, LocalDateTime disabledAt,
                                                  String dedupeKey);

    MailEnqueueResult sendRecoveryCodesRegeneratedNotice(Long userId, String toEmail,
                                                         LocalDateTime regeneratedAt, String dedupeKey);

    MailEnqueueResult sendAccountDeletionConfirm(Long userId, String toEmail, Long tokenId,
                                                 String link, LocalDateTime expiresAt, String dedupeKey);

    MailEnqueueResult sendTwoFactorResetByAdminNotice(Long userId, String toEmail, LocalDateTime resetAt,
                                                      String dedupeKey);

    MailEnqueueResult sendTwoFactorRequiredByAdminNotice(Long userId, String toEmail,
                                                         LocalDateTime requiredAt, String dedupeKey);

    MailEnqueueResult sendForceLogoutByAdminNotice(Long userId, String toEmail, LocalDateTime revokedAt,
                                                   String dedupeKey);

    /**
     * 封禁到期自动解除的唤醒邮件（到期自动解封轮次新增）。
     *
     * <p>走账号安全通道（{@code transactional=1}、{@code category=SECURITY}）：封禁期间用户
     * 无法登录看站内信，且普通通知邮件受偏好总开关与免打扰约束，只有这条通道能保证送达。
     */
    MailEnqueueResult sendAccountUnbannedNotice(Long userId, String toEmail, LocalDateTime unbannedAt,
                                                String dedupeKey);

    /**
     * 封禁申诉结果安全邮件（申诉系统新增）。
     *
     * <p>走账号安全通道（{@code transactional=1}、{@code category=SECURITY}、无退订链接）：
     * 封禁期间用户无法登录看站内信，且普通通知邮件仍受「邮件总开关」约束
     * （{@code EmailPreferenceServiceImpl#isEnabled}），只有这条通道能保证送达。
     *
     * @param approved    申诉是否通过
     * @param appealLabel 申诉类型中文名（本通道固定「账号封禁」）
     * @param handleNote  驳回原因（通过时可为 null）
     */
    MailEnqueueResult sendAppealResolvedNotice(Long userId, String toEmail, boolean approved,
                                               String appealLabel, String handleNote,
                                               LocalDateTime resolvedAt, String dedupeKey);
}
