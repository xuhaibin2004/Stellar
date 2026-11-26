package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.mail.domain.service.MailStatus;
import com.stellarloft.mail.domain.service.MailTemplates;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.MailUserDirectoryMapper;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.AccountMailService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.Function;

/**
 * 事务性账号邮件实现：只入队 outbox（transactional=1），不查偏好、不限流、不退订。
 * 日志只记 outboxId / userId / templateCode，不打印收件邮箱、主题、正文、链接。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountMailServiceImpl implements AccountMailService {

    private final EmailOutboxMapper outboxMapper;
    private final MailUserDirectoryMapper userDirectoryMapper;
    private final MailProperties properties;
    private final Clock clock;

    @Override
    @Transactional
    public MailEnqueueResult sendRegistrationCode(String toEmail, String code, LocalDateTime expiresAt,
                                                  String dedupeKey) {
        if (!StringUtils.hasText(toEmail)) {
            return MailEnqueueResult.skipped("EMPTY_EMAIL");
        }
        MailTemplates.RenderedMail rendered =
                MailTemplates.registrationCode(code, expiresAt, settingsUrl());
        return insertAnonymous(toEmail, "REGISTER_CODE", dedupe(dedupeKey), rendered);
    }

    @Override
    @Transactional
    public MailEnqueueResult sendEmailVerification(Long userId, String toEmail, Long tokenId,
                                                   String link, LocalDateTime expiresAt, String dedupeKey) {
        return insert(userId, toEmail, "VERIFY_EMAIL", accountKey(dedupeKey, tokenId),
                nickname -> MailTemplates.verifyEmail(nickname, link, expiresAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendEmailChangeConfirmation(Long userId, String newEmail, Long tokenId,
                                                         String link, LocalDateTime expiresAt, String dedupeKey) {
        return insert(userId, newEmail, "CHANGE_EMAIL", accountKey(dedupeKey, tokenId),
                nickname -> MailTemplates.changeEmail(nickname, newEmail, link, expiresAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendEmailChangedNotice(Long userId, String oldEmail, String newEmail,
                                                    LocalDateTime changedAt, String dedupeKey) {
        return insert(userId, oldEmail, "EMAIL_CHANGED", dedupe(dedupeKey),
                nickname -> MailTemplates.emailChanged(nickname, newEmail, changedAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendPasswordReset(Long userId, String toEmail, Long tokenId,
                                               String link, LocalDateTime expiresAt, String dedupeKey) {
        return insert(userId, toEmail, "RESET_PASSWORD", accountKey(dedupeKey, tokenId),
                nickname -> MailTemplates.resetPassword(nickname, link, expiresAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendPasswordChangedNotice(Long userId, String toEmail, LocalDateTime changedAt,
                                                       String dedupeKey) {
        return insert(userId, toEmail, "PASSWORD_CHANGED", dedupe(dedupeKey),
                nickname -> MailTemplates.passwordChanged(nickname, changedAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendTwoFactorEnabledNotice(Long userId, String toEmail, LocalDateTime enabledAt,
                                                        String dedupeKey) {
        return insert(userId, toEmail, "TWO_FACTOR_ENABLED", dedupe(dedupeKey),
                nickname -> MailTemplates.twoFactorEnabled(nickname, enabledAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendTwoFactorDisabledNotice(Long userId, String toEmail, LocalDateTime disabledAt,
                                                         String dedupeKey) {
        return insert(userId, toEmail, "TWO_FACTOR_DISABLED", dedupe(dedupeKey),
                nickname -> MailTemplates.twoFactorDisabled(nickname, disabledAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendRecoveryCodesRegeneratedNotice(Long userId, String toEmail,
                                                                LocalDateTime regeneratedAt, String dedupeKey) {
        return insert(userId, toEmail, "RECOVERY_CODES_REGENERATED", dedupe(dedupeKey),
                nickname -> MailTemplates.recoveryCodesRegenerated(nickname, regeneratedAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendAccountDeletionConfirm(Long userId, String toEmail, Long tokenId,
                                                        String link, LocalDateTime expiresAt, String dedupeKey) {
        return insert(userId, toEmail, "DELETE_ACCOUNT", accountKey(dedupeKey, tokenId),
                nickname -> MailTemplates.accountDeletionConfirm(nickname, link, expiresAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendTwoFactorResetByAdminNotice(Long userId, String toEmail, LocalDateTime resetAt,
                                                             String dedupeKey) {
        return insert(userId, toEmail, "TWO_FACTOR_RESET_BY_ADMIN", dedupe(dedupeKey),
                nickname -> MailTemplates.twoFactorResetByAdmin(nickname, resetAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendTwoFactorRequiredByAdminNotice(Long userId, String toEmail,
                                                                LocalDateTime requiredAt, String dedupeKey) {
        return insert(userId, toEmail, "TWO_FACTOR_REQUIRED_BY_ADMIN", dedupe(dedupeKey),
                nickname -> MailTemplates.twoFactorRequiredByAdmin(nickname, requiredAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendForceLogoutByAdminNotice(Long userId, String toEmail, LocalDateTime revokedAt,
                                                          String dedupeKey) {
        return insert(userId, toEmail, "FORCE_LOGOUT_BY_ADMIN", dedupe(dedupeKey),
                nickname -> MailTemplates.forceLogoutByAdmin(nickname, revokedAt, settingsUrl()));
    }

    @Override
    @Transactional
    public MailEnqueueResult sendAccountUnbannedNotice(Long userId, String toEmail, LocalDateTime unbannedAt,
                                                       String dedupeKey) {
        return insert(userId, toEmail, "ACCOUNT_UNBANNED", dedupe(dedupeKey),
                nickname -> MailTemplates.accountUnbanned(nickname, unbannedAt, settingsUrl()));
    }

    private MailEnqueueResult insert(Long userId, String toEmail, String templateCode, String dedupeKey,
                                     Function<String, MailTemplates.RenderedMail> renderer) {
        if (!StringUtils.hasText(toEmail)) {
            return MailEnqueueResult.skipped("EMPTY_EMAIL");
        }
        MailUserView user = userDirectoryMapper.findById(userId).orElse(null);
        if (user == null) {
            return MailEnqueueResult.skipped("USER_NOT_FOUND");
        }
        MailTemplates.RenderedMail rendered = renderer.apply(user.displayNickname());
        LocalDateTime now = LocalDateTime.now(clock);

        EmailOutbox row = new EmailOutbox();
        row.setUserId(userId);
        row.setToEmail(toEmail);
        row.setCategory(MailCategory.SECURITY.name());
        row.setTransactional(1);
        row.setTemplateCode(templateCode);
        row.setSubject(rendered.subject());
        row.setBodyText(rendered.text());
        row.setBodyHtml(rendered.html());
        row.setUnsubscribeUrl(null);
        row.setStatus(MailStatus.PENDING);
        row.setAttempts(0);
        row.setNextAttemptAt(now);
        row.setDedupeKey(dedupeKey);
        row.setNotificationId(null);
        try {
            outboxMapper.insert(row);
            log.info("账号邮件入队: outboxId={}, userId={}, templateCode={}",
                    row.getId(), userId, templateCode);
            return MailEnqueueResult.queued(row.getId());
        } catch (DuplicateKeyException e) {
            Long existingId = outboxMapper.findIdByDedupeKey(dedupeKey);
            if (existingId != null) {
                return MailEnqueueResult.queued(existingId);
            }
            return MailEnqueueResult.skipped("DUPLICATE_KEY");
        }
    }

    /**
     * 无用户行的账号邮件（当前只有注册验证码）：跳过昵称目录查询，{@code user_id} 写 NULL。
     *
     * <p>{@code EmailDispatcher} 对 {@code user_id = null} 的行会跳过「用户已删除」检查，
     * 且 {@code transactional = 1} 使其不进入偏好 / 免打扰分支，因此可以直接投递。
     */
    private MailEnqueueResult insertAnonymous(String toEmail, String templateCode, String dedupeKey,
                                              MailTemplates.RenderedMail rendered) {
        LocalDateTime now = LocalDateTime.now(clock);

        EmailOutbox row = new EmailOutbox();
        row.setUserId(null);
        row.setToEmail(toEmail);
        row.setCategory(MailCategory.SECURITY.name());
        row.setTransactional(1);
        row.setTemplateCode(templateCode);
        row.setSubject(rendered.subject());
        row.setBodyText(rendered.text());
        row.setBodyHtml(rendered.html());
        row.setUnsubscribeUrl(null);
        row.setStatus(MailStatus.PENDING);
        row.setAttempts(0);
        row.setNextAttemptAt(now);
        row.setDedupeKey(dedupeKey);
        row.setNotificationId(null);
        try {
            outboxMapper.insert(row);
            log.info("注册验证码邮件入队: outboxId={}, templateCode={}", row.getId(), templateCode);
            return MailEnqueueResult.queued(row.getId());
        } catch (DuplicateKeyException e) {
            Long existingId = outboxMapper.findIdByDedupeKey(dedupeKey);
            if (existingId != null) {
                return MailEnqueueResult.queued(existingId);
            }
            return MailEnqueueResult.skipped("DUPLICATE_KEY");
        }
    }

    private static String accountKey(String dedupeKey, Long tokenId) {
        return StringUtils.hasText(dedupeKey) ? dedupeKey : "A:" + tokenId;
    }

    private static String dedupe(String dedupeKey) {
        return StringUtils.hasText(dedupeKey) ? dedupeKey : "A:" + UUID.randomUUID();
    }

    private String settingsUrl() {
        return properties.getBaseUrl() + "/settings/account";
    }
}
