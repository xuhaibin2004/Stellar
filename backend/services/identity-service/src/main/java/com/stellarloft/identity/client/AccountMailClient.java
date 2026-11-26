package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.AccountTokenMailRequest;
import com.stellarloft.mail.api.ClearSuppressionByEmailRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.api.RegistrationCodeMailRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 账号域邮件 RPC 门面。普通通知 best-effort 并返回真实降级结果；注销确认与 Outbox 通知使用 required 方法。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountMailClient {

    private final AccountMailFeignApi accountMailFeignApi;

    /**
     * 注册邮箱验证码（I7）：账号尚未创建，因此没有 userId / tokenId。
     *
     * <p>用 required 语义：验证码邮件发不出去就等于注册不可用，必须让调用方拿到明确失败，
     * 不能像普通通知那样静默降级。
     */
    public MailEnqueueResult sendRegistrationCode(String toEmail, String code,
                                                  LocalDateTime expiresAt, String dedupeKey) {
        RegistrationCodeMailRequest request =
                new RegistrationCodeMailRequest(toEmail, code, expiresAt, dedupeKey);
        return runRequired("ACCOUNT_TOKEN:REGISTER_CODE", null,
                () -> accountMailFeignApi.sendRegistrationCode(request));
    }

    public MailEnqueueResult sendEmailVerification(Long userId, String toEmail, Long tokenId,
                                                    String link, LocalDateTime expiresAt) {
        return sendEmailVerification(userId, toEmail, tokenId, link, expiresAt,
                tokenDedupeKey("VERIFY_EMAIL", tokenId));
    }

    public MailEnqueueResult sendEmailVerification(Long userId, String toEmail, Long tokenId,
                                                    String link, LocalDateTime expiresAt, String dedupeKey) {
        return sendTokenMail("VERIFY_EMAIL", userId, toEmail, tokenId, link, expiresAt, dedupeKey);
    }

    public MailEnqueueResult sendEmailChangeConfirmation(Long userId, String toEmail, Long tokenId,
                                                          String link, LocalDateTime expiresAt) {
        return sendEmailChangeConfirmation(userId, toEmail, tokenId, link, expiresAt,
                tokenDedupeKey("CHANGE_EMAIL", tokenId));
    }

    public MailEnqueueResult sendEmailChangeConfirmation(Long userId, String toEmail, Long tokenId,
                                                          String link, LocalDateTime expiresAt, String dedupeKey) {
        return sendTokenMail("CHANGE_EMAIL", userId, toEmail, tokenId, link, expiresAt, dedupeKey);
    }

    public MailEnqueueResult sendPasswordReset(Long userId, String toEmail, Long tokenId,
                                                String link, LocalDateTime expiresAt) {
        return sendPasswordReset(userId, toEmail, tokenId, link, expiresAt,
                tokenDedupeKey("RESET_PASSWORD", tokenId));
    }

    public MailEnqueueResult sendPasswordReset(Long userId, String toEmail, Long tokenId,
                                                String link, LocalDateTime expiresAt, String dedupeKey) {
        return sendTokenMail("RESET_PASSWORD", userId, toEmail, tokenId, link, expiresAt, dedupeKey);
    }

    public MailEnqueueResult sendAccountDeletionConfirmRequired(Long userId, String toEmail, Long tokenId,
                                                                String link, LocalDateTime expiresAt,
                                                                String dedupeKey) {
        return sendTokenMailRequired("DELETE_ACCOUNT", userId, toEmail, tokenId, link, expiresAt, dedupeKey);
    }

    public MailEnqueueResult sendEmailChangedNotice(Long userId, String toEmail, String newEmail,
                                                     LocalDateTime occurredAt) {
        return sendEmailChangedNotice(userId, toEmail, newEmail, occurredAt,
                noticeDedupeKey("EMAIL_CHANGED", userId));
    }

    public MailEnqueueResult sendEmailChangedNotice(Long userId, String toEmail, String newEmail,
                                                     LocalDateTime occurredAt, String dedupeKey) {
        return sendNoticeMail("EMAIL_CHANGED", userId, toEmail, newEmail, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendPasswordChangedNotice(Long userId, String toEmail, LocalDateTime occurredAt) {
        return sendPasswordChangedNotice(userId, toEmail, occurredAt, noticeDedupeKey("PASSWORD_CHANGED", userId));
    }

    public MailEnqueueResult sendPasswordChangedNotice(Long userId, String toEmail, LocalDateTime occurredAt,
                                                        String dedupeKey) {
        return sendNoticeMail("PASSWORD_CHANGED", userId, toEmail, null, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendTwoFactorEnabledNotice(Long userId, String toEmail, LocalDateTime occurredAt) {
        return sendTwoFactorEnabledNotice(userId, toEmail, occurredAt, noticeDedupeKey("TWO_FACTOR_ENABLED", userId));
    }

    public MailEnqueueResult sendTwoFactorEnabledNotice(Long userId, String toEmail, LocalDateTime occurredAt,
                                                        String dedupeKey) {
        return sendNoticeMail("TWO_FACTOR_ENABLED", userId, toEmail, null, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendTwoFactorDisabledNotice(Long userId, String toEmail, LocalDateTime occurredAt) {
        return sendTwoFactorDisabledNotice(userId, toEmail, occurredAt,
                noticeDedupeKey("TWO_FACTOR_DISABLED", userId));
    }

    public MailEnqueueResult sendTwoFactorDisabledNotice(Long userId, String toEmail, LocalDateTime occurredAt,
                                                         String dedupeKey) {
        return sendNoticeMail("TWO_FACTOR_DISABLED", userId, toEmail, null, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendRecoveryCodesRegeneratedNotice(Long userId, String toEmail,
                                                                LocalDateTime occurredAt) {
        return sendRecoveryCodesRegeneratedNotice(userId, toEmail, occurredAt,
                noticeDedupeKey("RECOVERY_CODES_REGENERATED", userId));
    }

    public MailEnqueueResult sendRecoveryCodesRegeneratedNotice(Long userId, String toEmail,
                                                                LocalDateTime occurredAt, String dedupeKey) {
        return sendNoticeMail("RECOVERY_CODES_REGENERATED", userId, toEmail, null, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendTwoFactorResetByAdminNotice(Long userId, String toEmail, LocalDateTime occurredAt) {
        return sendTwoFactorResetByAdminNotice(userId, toEmail, occurredAt,
                noticeDedupeKey("TWO_FACTOR_RESET_BY_ADMIN", userId));
    }

    public MailEnqueueResult sendTwoFactorResetByAdminNotice(Long userId, String toEmail, LocalDateTime occurredAt,
                                                             String dedupeKey) {
        return sendNoticeMail("TWO_FACTOR_RESET_BY_ADMIN", userId, toEmail, null, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendTwoFactorRequiredByAdminNotice(Long userId, String toEmail,
                                                                LocalDateTime occurredAt) {
        return sendTwoFactorRequiredByAdminNotice(userId, toEmail, occurredAt,
                noticeDedupeKey("TWO_FACTOR_REQUIRED_BY_ADMIN", userId));
    }

    public MailEnqueueResult sendTwoFactorRequiredByAdminNotice(Long userId, String toEmail,
                                                                LocalDateTime occurredAt, String dedupeKey) {
        return sendNoticeMail("TWO_FACTOR_REQUIRED_BY_ADMIN", userId, toEmail, null, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendForceLogoutByAdminNotice(Long userId, String toEmail, LocalDateTime occurredAt) {
        return sendForceLogoutByAdminNotice(userId, toEmail, occurredAt, noticeDedupeKey("FORCE_LOGOUT", userId));
    }

    public MailEnqueueResult sendForceLogoutByAdminNotice(Long userId, String toEmail, LocalDateTime occurredAt,
                                                          String dedupeKey) {
        return sendNoticeMail("FORCE_LOGOUT", userId, toEmail, null, occurredAt, dedupeKey);
    }

    public MailEnqueueResult sendAccountNoticeRequired(String noticeType, Long userId, String toEmail,
                                                       String newEmail, LocalDateTime occurredAt, String dedupeKey) {
        return sendNoticeMailRequired(noticeType, userId, toEmail, newEmail, occurredAt, dedupeKey);
    }

    public void deleteUserMailData(Long userId) {
        if (userId != null) {
            runRequiredVoid("DELETE_USER_MAIL_DATA", userId, () -> accountMailFeignApi.deleteUserMailData(userId));
        }
    }

    public void clearSuppressionByEmail(String email) {
        if (StringUtils.hasText(email)) {
            runSafelyVoid("CLEAR_SUPPRESSION_BY_EMAIL", null,
                    () -> accountMailFeignApi.clearSuppressionByEmail(new ClearSuppressionByEmailRequest(email)));
        }
    }

    private MailEnqueueResult sendTokenMail(String purpose, Long userId, String toEmail, Long tokenId,
                                            String link, LocalDateTime expiresAt, String dedupeKey) {
        AccountTokenMailRequest request =
                new AccountTokenMailRequest(purpose, userId, toEmail, tokenId, link, expiresAt, dedupeKey);
        return runSafely("ACCOUNT_TOKEN:" + purpose, userId, () -> accountMailFeignApi.sendAccountToken(request));
    }

    private MailEnqueueResult sendTokenMailRequired(String purpose, Long userId, String toEmail, Long tokenId,
                                                    String link, LocalDateTime expiresAt, String dedupeKey) {
        AccountTokenMailRequest request =
                new AccountTokenMailRequest(purpose, userId, toEmail, tokenId, link, expiresAt, dedupeKey);
        return runRequired("ACCOUNT_TOKEN:" + purpose, userId, () -> accountMailFeignApi.sendAccountToken(request));
    }

    private MailEnqueueResult sendNoticeMail(String noticeType, Long userId, String toEmail,
                                             String newEmail, LocalDateTime occurredAt, String dedupeKey) {
        AccountNoticeMailRequest request =
                new AccountNoticeMailRequest(noticeType, userId, toEmail, newEmail, occurredAt, dedupeKey);
        return runSafely("ACCOUNT_NOTICE:" + noticeType, userId, () -> accountMailFeignApi.sendAccountNotice(request));
    }

    private MailEnqueueResult sendNoticeMailRequired(String noticeType, Long userId, String toEmail,
                                                     String newEmail, LocalDateTime occurredAt, String dedupeKey) {
        AccountNoticeMailRequest request =
                new AccountNoticeMailRequest(noticeType, userId, toEmail, newEmail, occurredAt, dedupeKey);
        return runRequired("ACCOUNT_NOTICE:" + noticeType, userId, () -> accountMailFeignApi.sendAccountNotice(request));
    }

    private MailEnqueueResult runSafely(String operation, Long userId,
                                        Supplier<ApiResponse<MailEnqueueResult>> call) {
        try {
            return unwrap(operation, userId, call.get(), false);
        } catch (BizException e) {
            return MailEnqueueResult.skipped("MAIL_RPC_FAILED");
        } catch (Exception e) {
            log.warn("stellar-mail 内部调用不可用（best-effort）: op={}, userId={}, err={}",
                    operation, userId, e.getClass().getSimpleName());
            return MailEnqueueResult.skipped("MAIL_RPC_UNAVAILABLE");
        }
    }

    private MailEnqueueResult runRequired(String operation, Long userId,
                                          Supplier<ApiResponse<MailEnqueueResult>> call) {
        try {
            return unwrap(operation, userId, call.get(), true);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("stellar-mail required 调用不可用: op={}, userId={}, err={}",
                    operation, userId, e.getClass().getSimpleName());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "邮件服务调用失败");
        }
    }

    private MailEnqueueResult unwrap(String operation, Long userId, ApiResponse<MailEnqueueResult> response,
                                     boolean required) {
        if (response == null || response.code() != ErrorCode.SUCCESS.getCode() || response.data() == null) {
            String reason = response == null ? "EMPTY_RESPONSE"
                    : response.code() != ErrorCode.SUCCESS.getCode() ? "REMOTE_" + response.code() : "EMPTY_RESULT";
            log.warn("stellar-mail 内部调用未入队: op={}, userId={}, reason={}", operation, userId, reason);
            if (required) {
                throw new BizException(ErrorCode.INTERNAL_ERROR, "邮件服务调用失败");
            }
            return MailEnqueueResult.skipped(reason);
        }
        MailEnqueueResult result = response.data();
        if (!"QUEUED".equals(result.status())) {
            log.warn("stellar-mail 内部调用未入队: op={}, userId={}, status={}, reason={}",
                    operation, userId, result.status(), result.reason());
        }
        return result;
    }

    private void runSafelyVoid(String operation, Long userId, Supplier<ApiResponse<Void>> call) {
        try {
            ApiResponse<Void> response = call.get();
            if (response == null || response.code() != ErrorCode.SUCCESS.getCode()) {
                log.warn("stellar-mail best-effort 清理未执行: op={}, userId={}, code={}",
                        operation, userId, response == null ? null : response.code());
            }
        } catch (Exception e) {
            log.warn("stellar-mail best-effort 清理不可用: op={}, userId={}, err={}",
                    operation, userId, e.getClass().getSimpleName());
        }
    }

    /** 注销清理不能静默失败：非零业务码或异常一律上抛。 */
    private void runRequiredVoid(String operation, Long userId, Supplier<ApiResponse<Void>> call) {
        try {
            ApiResponse<Void> response = call.get();
            if (response == null || response.code() != ErrorCode.SUCCESS.getCode()) {
                throw new BizException(ErrorCode.INTERNAL_ERROR, "邮件数据清理失败");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("stellar-mail 注销清理不可用: op={}, userId={}, err={}",
                    operation, userId, e.getClass().getSimpleName());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "邮件数据清理失败");
        }
    }

    private static String tokenDedupeKey(String purpose, Long tokenId) {
        return "account-token:" + purpose + ":" + tokenId;
    }

    private static String noticeDedupeKey(String noticeType, Long userId) {
        return "account-notice:" + noticeType + ":" + userId + ":" + UUID.randomUUID();
    }
}
