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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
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
 *
 * <p>请求体 DTO 位于零框架依赖的 common-api（纯 Record，无 jakarta 校验注解），
 * 因此本类<b>不使用</b> {@code @Valid}，全部必填项在各端点内显式校验并抛
 * {@link ErrorCode#VALIDATION_FAILED}，避免空字段一路传到 {@code switch} / {@code stream()}
 * 才抛 NPE 变成 500。
 */
@Slf4j
@Hidden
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
    public ApiResponse<MailEnqueueResult> sendAccountToken(@RequestBody AccountTokenMailRequest request) {
        requireNonNull(request, "请求体不能为空");
        String purpose = requireText(request.purpose(), "账号邮件用途不能为空");
        Long userId = requirePositive(request.userId(), "userId 必须为正整数");
        String toEmail = requireText(request.toEmail(), "收件邮箱不能为空");
        Long tokenId = requirePositive(request.tokenId(), "tokenId 必须为正整数");
        String link = requireText(request.link(), "确认链接不能为空");
        requireNonNull(request.expiresAt(), "有效期不能为空");
        String dedupeKey = requireText(request.dedupeKey(), "去重键不能为空");

        MailEnqueueResult result = switch (purpose) {
            case "VERIFY_EMAIL" -> accountMailService.sendEmailVerification(
                    userId, toEmail, tokenId, link, request.expiresAt(), dedupeKey);
            case "CHANGE_EMAIL" -> accountMailService.sendEmailChangeConfirmation(
                    userId, toEmail, tokenId, link, request.expiresAt(), dedupeKey);
            case "RESET_PASSWORD" -> accountMailService.sendPasswordReset(
                    userId, toEmail, tokenId, link, request.expiresAt(), dedupeKey);
            case "DELETE_ACCOUNT" -> accountMailService.sendAccountDeletionConfirm(
                    userId, toEmail, tokenId, link, request.expiresAt(), dedupeKey);
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "不支持的账号邮件用途");
        };
        return ApiResponse.ok(result);
    }

    /** I7：注册邮箱验证码（账号尚未创建，无 userId / tokenId） */
    @PostMapping("/registration-code")
    public ApiResponse<MailEnqueueResult> sendRegistrationCode(@RequestBody RegistrationCodeMailRequest request) {
        // 契约 DTO 位于零框架依赖的 common-api，没有 jakarta 校验注解，这里显式校验
        requireNonNull(request, "请求体不能为空");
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

    /**
     * I2：账号安全变更通知邮件。
     *
     * <p>{@code toEmail} 刻意不做非空校验：手机号注册 / 第三方登录的账号可能没有邮箱，
     * 下游 {@code AccountMailServiceImpl} 会以 {@code SKIPPED(EMPTY_EMAIL)} 静默跳过，
     * 这是既定业务语义，不能升级成 400 让上游告警。
     */
    @PostMapping("/account-notice")
    public ApiResponse<MailEnqueueResult> sendAccountNotice(@RequestBody AccountNoticeMailRequest request) {
        requireNonNull(request, "请求体不能为空");
        String noticeType = requireText(request.noticeType(), "账号通知类型不能为空");
        Long userId = requirePositive(request.userId(), "userId 必须为正整数");
        requireNonNull(request.occurredAt(), "发生时间不能为空");
        String dedupeKey = requireText(request.dedupeKey(), "去重键不能为空");

        MailEnqueueResult result = switch (noticeType) {
            case "EMAIL_CHANGED" -> {
                if (!StringUtils.hasText(request.newEmail())) {
                    throw new BizException(ErrorCode.VALIDATION_FAILED, "EMAIL_CHANGED 必须提供 newEmail");
                }
                yield accountMailService.sendEmailChangedNotice(
                        userId, request.toEmail(), request.newEmail(), request.occurredAt(), dedupeKey);
            }
            case "PASSWORD_CHANGED" -> accountMailService.sendPasswordChangedNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case "TWO_FACTOR_ENABLED" -> accountMailService.sendTwoFactorEnabledNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case "TWO_FACTOR_DISABLED" -> accountMailService.sendTwoFactorDisabledNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case "RECOVERY_CODES_REGENERATED" -> accountMailService.sendRecoveryCodesRegeneratedNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case "TWO_FACTOR_RESET_BY_ADMIN" -> accountMailService.sendTwoFactorResetByAdminNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case "TWO_FACTOR_REQUIRED_BY_ADMIN" -> accountMailService.sendTwoFactorRequiredByAdminNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case "FORCE_LOGOUT" -> accountMailService.sendForceLogoutByAdminNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case "ACCOUNT_UNBANNED" -> accountMailService.sendAccountUnbannedNotice(
                    userId, request.toEmail(), request.occurredAt(), dedupeKey);
            case AccountNoticeMailRequest.NOTICE_TYPE_APPEAL_RESOLVED -> {
                // 申诉结果必须带结论：正文不能含糊（封禁用户只有这一条通道能看到结果）
                if (request.appealApproved() == null) {
                    throw new BizException(ErrorCode.VALIDATION_FAILED,
                            "APPEAL_RESOLVED 必须提供 appealApproved");
                }
                yield accountMailService.sendAppealResolvedNotice(userId, request.toEmail(),
                        request.appealApproved(), "账号封禁", request.appealHandleNote(),
                        request.occurredAt(), dedupeKey);
            }
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "不支持的账号通知类型");
        };
        return ApiResponse.ok(result);
    }

    /** I3：站内通知同步邮件入队 */
    @PostMapping("/notifications")
    public ApiResponse<Void> enqueueNotification(@RequestBody InternalMailTriggerRequest request) {
        requireNonNull(request, "请求体不能为空");
        Long recipientId = requirePositive(request.recipientId(), "recipientId 必须为正整数");
        String categoryValue = requireText(request.category(), "通知邮件类别不能为空");
        Long notificationId = requirePositive(request.notificationId(), "notificationId 必须为正整数");
        String content = requireText(request.content(), "通知内容不能为空");

        MailCategory category = MailCategory.parse(categoryValue);
        if (category == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不支持的通知邮件类别");
        }
        emailNotificationService.enqueue(new MailTrigger(
                recipientId, category, notificationId, content, request.linkPath()));
        return ApiResponse.ok();
    }

    /** I4：定时摘要邮件入队 */
    @PostMapping("/digests")
    public ApiResponse<Void> enqueueDigest(@RequestBody InternalDigestMailTriggerRequest request) {
        requireNonNull(request, "请求体不能为空");
        Long recipientId = requirePositive(request.recipientId(), "recipientId 必须为正整数");
        Long digestId = requirePositive(request.digestId(), "digestId 必须为正整数");
        Long notificationId = requirePositive(request.notificationId(), "notificationId 必须为正整数");
        String frequencyLabel = requireText(request.frequencyLabel(), "摘要频率文案不能为空");
        requireNonNull(request.periodStart(), "统计周期开始时间不能为空");
        requireNonNull(request.periodEnd(), "统计周期结束时间不能为空");
        List<InternalDigestMailTriggerRequest.GroupItem> items = request.groups();
        if (items == null || items.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "摘要分组不能为空");
        }

        List<DigestMailGroup> groups = new java.util.ArrayList<>(items.size());
        for (InternalDigestMailTriggerRequest.GroupItem item : items) {
            if (item == null) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "摘要分组项不能为空");
            }
            groups.add(new DigestMailGroup(item.label(), item.count(), item.sampleContent(), item.linkPath()));
        }
        emailNotificationService.enqueueDigest(new DigestMailTrigger(
                recipientId, digestId, notificationId,
                frequencyLabel, request.periodStart(), request.periodEnd(),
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
    public ApiResponse<Void> clearSuppressionByEmail(@RequestBody ClearSuppressionByEmailRequest request) {
        requireNonNull(request, "请求体不能为空");
        String email = requireText(request.email(), "邮箱不能为空");
        suppressionService.deleteByEmail(email);
        return ApiResponse.ok();
    }

    private static void requireNonNull(Object value, String message) {
        if (value == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, message);
        }
    }

    private static String requireText(String value, String message) {
        if (!StringUtils.hasText(value)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, message);
        }
        return value;
    }

    private static Long requirePositive(Long value, String message) {
        if (value == null || value <= 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, message);
        }
        return value;
    }
}
