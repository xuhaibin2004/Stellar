package com.stellarloft.mail.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.dto.DigestMailGroup;
import com.stellarloft.mail.dto.DigestMailTrigger;
import com.stellarloft.mail.dto.MailTrigger;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.AccountTokenMailRequest;
import com.stellarloft.mail.api.ClearSuppressionByEmailRequest;
import com.stellarloft.mail.api.RegistrationCodeMailRequest;
import com.stellarloft.mail.api.InternalDigestMailTriggerRequest;
import com.stellarloft.mail.api.InternalMailTriggerRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.service.AccountMailService;
import com.stellarloft.mail.service.EmailNotificationService;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.service.MailAccountCleanupService;
import com.stellarloft.mail.domain.service.MailCategory;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 邮件服务内部 RPC 端点（I1–I6）：供账号 / 通知服务通过服务名直连调用，
 * 由 {@link com.stellarloft.security.InternalTokenFilter} 校验 {@code X-Internal-Token}；
 * 不进 Swagger 文档（{@link Hidden}），网关亦不路由 {@code /internal/**}。
 */
@Slf4j
@Hidden
@Validated
@RestController
@RequestMapping("/internal/mails")
@RequiredArgsConstructor
public class InternalMailController {

    /** 注册验证码格式：6 位数字（与 identity 侧生成 / 校验口径一致） */
    private static final Pattern REGISTRATION_CODE_PATTERN = Pattern.compile("\\d{6}");

    private final AccountMailService accountMailService;
    private final EmailNotificationService emailNotificationService;
    private final MailAccountCleanupService cleanupService;
    private final EmailSuppressionService suppressionService;

    /** I1：带 token 确认链接的账号事务邮件 */
    @PostMapping("/account-token")
    public ApiResponse<MailEnqueueResult> sendAccountToken(@Valid @RequestBody AccountTokenMailRequest request) {
        MailEnqueueResult result = switch (request.purpose()) {
            case "VERIFY_EMAIL" -> accountMailService.sendEmailVerification(
                    request.userId(), request.toEmail(), request.tokenId(), request.link(), request.expiresAt(),
                    request.dedupeKey());
            case "CHANGE_EMAIL" -> accountMailService.sendEmailChangeConfirmation(
                    request.userId(), request.toEmail(), request.tokenId(), request.link(), request.expiresAt(),
                    request.dedupeKey());
            case "RESET_PASSWORD" -> accountMailService.sendPasswordReset(
                    request.userId(), request.toEmail(), request.tokenId(), request.link(), request.expiresAt(),
                    request.dedupeKey());
            case "DELETE_ACCOUNT" -> accountMailService.sendAccountDeletionConfirm(
                    request.userId(), request.toEmail(), request.tokenId(), request.link(), request.expiresAt(),
                    request.dedupeKey());
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "不支持的账号邮件用途");
        };
        return ApiResponse.ok(result);
    }

    /** I7：注册邮箱验证码（账号尚未创建，无 userId / tokenId） */
    @PostMapping("/registration-code")
    public ApiResponse<MailEnqueueResult> sendRegistrationCode(@RequestBody RegistrationCodeMailRequest request) {
        // 契约 DTO 位于零框架依赖的 common-api，没有 jakarta 校验注解，这里显式校验
        if (!StringUtils.hasText(request.toEmail())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "收件邮箱不能为空");
        }
        if (request.code() == null || !REGISTRATION_CODE_PATTERN.matcher(request.code()).matches()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "验证码必须是 6 位数字");
        }
        if (request.expiresAt() == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "验证码有效期不能为空");
        }
        if (!StringUtils.hasText(request.dedupeKey())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "去重键不能为空");
        }
        return ApiResponse.ok(accountMailService.sendRegistrationCode(
                request.toEmail().trim(), request.code(), request.expiresAt(), request.dedupeKey()));
    }

    /** I2：账号安全变更通知邮件 */
    @PostMapping("/account-notice")
    public ApiResponse<MailEnqueueResult> sendAccountNotice(@Valid @RequestBody AccountNoticeMailRequest request) {
        MailEnqueueResult result = switch (request.noticeType()) {
            case "EMAIL_CHANGED" -> {
                if (!StringUtils.hasText(request.newEmail())) {
                    throw new BizException(ErrorCode.VALIDATION_FAILED, "EMAIL_CHANGED 必须提供 newEmail");
                }
                yield accountMailService.sendEmailChangedNotice(
                        request.userId(), request.toEmail(), request.newEmail(), request.occurredAt(),
                        request.dedupeKey());
            }
            case "PASSWORD_CHANGED" -> accountMailService.sendPasswordChangedNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            case "TWO_FACTOR_ENABLED" -> accountMailService.sendTwoFactorEnabledNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            case "TWO_FACTOR_DISABLED" -> accountMailService.sendTwoFactorDisabledNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            case "RECOVERY_CODES_REGENERATED" -> accountMailService.sendRecoveryCodesRegeneratedNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            case "TWO_FACTOR_RESET_BY_ADMIN" -> accountMailService.sendTwoFactorResetByAdminNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            case "TWO_FACTOR_REQUIRED_BY_ADMIN" -> accountMailService.sendTwoFactorRequiredByAdminNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            case "FORCE_LOGOUT" -> accountMailService.sendForceLogoutByAdminNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            case "ACCOUNT_UNBANNED" -> accountMailService.sendAccountUnbannedNotice(
                    request.userId(), request.toEmail(), request.occurredAt(), request.dedupeKey());
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "不支持的账号通知类型");
        };
        return ApiResponse.ok(result);
    }

    /** I3：站内通知同步邮件入队 */
    @PostMapping("/notifications")
    public ApiResponse<Void> enqueueNotification(@Valid @RequestBody InternalMailTriggerRequest request) {
        MailCategory category = MailCategory.parse(request.category());
        if (category == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不支持的通知邮件类别");
        }
        emailNotificationService.enqueue(new MailTrigger(
                request.recipientId(), category, request.notificationId(), request.content(), request.linkPath()));
        return ApiResponse.ok();
    }

    /** I4：定时摘要邮件入队 */
    @PostMapping("/digests")
    public ApiResponse<Void> enqueueDigest(@Valid @RequestBody InternalDigestMailTriggerRequest request) {
        List<DigestMailGroup> groups = request.groups().stream()
                .map(item -> new DigestMailGroup(item.label(), item.count(), item.sampleContent(), item.linkPath()))
                .toList();
        emailNotificationService.enqueueDigest(new DigestMailTrigger(
                request.recipientId(), request.digestId(), request.notificationId(),
                request.frequencyLabel(), request.periodStart(), request.periodEnd(),
                request.notificationCount(), request.actorCount(), request.groupCount(), groups));
        return ApiResponse.ok();
    }

    /** I5：账号注销清理该用户全部邮件域数据（偏好 / 退订令牌 / 抑制记录） */
    @DeleteMapping("/users/{userId}")
    public ApiResponse<Void> deleteUserMailData(@PathVariable Long userId) {
        cleanupService.deleteUserMailData(userId);
        return ApiResponse.ok();
    }

    /** I6：邮箱换绑确认后清除该地址的历史投递抑制记录 */
    @PostMapping("/suppressions/clear-by-email")
    public ApiResponse<Void> clearSuppressionByEmail(@Valid @RequestBody ClearSuppressionByEmailRequest request) {
        suppressionService.deleteByEmail(request.email());
        return ApiResponse.ok();
    }
}
