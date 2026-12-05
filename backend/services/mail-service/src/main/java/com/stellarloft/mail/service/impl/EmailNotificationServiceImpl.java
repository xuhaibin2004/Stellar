package com.stellarloft.mail.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.dto.DigestMailTrigger;
import com.stellarloft.mail.dto.MailTrigger;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.client.IdentityMailUserClient;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.EmailNotificationService;
import com.stellarloft.mail.service.EmailPreferenceService;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.service.EmailUnsubscribeService;
import com.stellarloft.mail.support.MailRateLimiter;
import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.mail.domain.service.MailStatus;
import com.stellarloft.mail.domain.service.MailTemplates;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 邮件入队实现。
 *
 * <p>过滤顺序（任何一步不通过都静默返回，站内通知不受影响）：
 * 参数完整 → 邮件偏好 → 收件邮箱 → 抑制 → 小时限流 → 渲染 → 去重插入。
 *
 * <p>注意三点易错语义：
 * <ul>
 *   <li>SECURITY 不受小时限流：处罚 / 审核结果不能被前面的社交邮件挤掉；</li>
 *   <li>超限只记 debug 并 return，<b>不写 SKIPPED 行</b>；频控使用独立原子桶，
 *       不会把 SKIPPED 行算进限流；</li>
 *   <li>免打扰窗口内的普通 / 摘要邮件把 {@code next_attempt_at} 推到窗口结束并写
 *       {@code deferred_until}；SECURITY / TEST 直发。免打扰不绕过偏好与限流。</li>
 * </ul>
 *
 * <p>日志只记 outboxId / userId / category / notificationId / deferredUntil，不打印邮箱、主题与正文。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailNotificationServiceImpl implements EmailNotificationService {

    private final EmailPreferenceService preferenceService;
    private final EmailUnsubscribeService unsubscribeService;
    private final EmailOutboxMapper outboxMapper;
    private final IdentityMailUserClient userDirectory;
    private final MailProperties properties;
    private final EmailSuppressionService suppressionService;
    private final MailRateLimiter mailRateLimiter;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    @Override
    public void enqueue(MailTrigger trigger) {
        if (trigger == null || trigger.recipientId() == null || trigger.notificationId() == null
                || trigger.category() == null) {
            return;
        }
        if (!preferenceService.isEnabled(trigger.recipientId(), trigger.category())) {
            return;
        }
        // 目录查询是跨服务 Feign：必须在事务外，否则连接在整个远程往返期间被占住
        MailUserView user = userDirectory.findById(trigger.recipientId()).orElse(null);
        if (user == null || user.getEmail() == null || user.getEmail().isBlank()) {
            return;
        }
        // 抑制闸：硬退信地址不再写 outbox 行（投递闸兜底并发窗口内的老行）
        if (trigger.category().isUnsubscribable() && suppressionService.isSuppressed(user.getEmail())) {
            log.info("邮件抑制命中，跳过入队: userId={}, category={}", trigger.recipientId(), trigger.category());
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        // SECURITY 不受小时限流：处罚 / 审核结果不能被前面的社交邮件挤掉
        if (trigger.category() != MailCategory.SECURITY
                && !mailRateLimiter.tryAcquire(trigger.recipientId(), "hourly",
                properties.getHourlyLimit(), Duration.ofHours(1))) {
            log.debug("邮件小时限流: userId={}, category={}", trigger.recipientId(), trigger.category());
            return;
        }
        // 免打扰：SECURITY 直发，其余类别（含 DIGEST）窗口内延迟到窗口结束
        LocalDateTime quietEnd = trigger.category() == MailCategory.SECURITY
                ? null
                : preferenceService.quietEndFor(trigger.recipientId(), now).orElse(null);

        String link = properties.getBaseUrl() + normalizePath(trigger.linkPath());

        try {
            // 事务只覆盖「退订 token 签发 + outbox 单行插入」，两者必须原子
            transactionTemplate.executeWithoutResult(status -> {
                String token = trigger.category().isUnsubscribable()
                        ? unsubscribeService.issue(trigger.recipientId(), trigger.category()).getToken()
                        : null;
                String unsubscribeUrl = token == null
                        ? null
                        : properties.getBaseUrl() + "/unsubscribe?token=" + token;
                // RFC 8058 一键退订端点与退订页共用同一个 token（不要 issue 两次）；SECURITY/TEST 为 null
                String oneClickUrl = token == null
                        ? null
                        : properties.getApiBaseUrl() + "/api/emails/one-click-unsubscribe?token=" + token;
                MailTemplates.RenderedMail rendered = MailTemplates.notification(
                        trigger.category(), user.displayNickname(), trigger.content(), link, unsubscribeUrl,
                        properties.getBaseUrl() + "/settings/email");
                EmailOutbox row = build(trigger.recipientId(), user.getEmail(), trigger.category(),
                        rendered, unsubscribeUrl, oneClickUrl, "N:" + trigger.notificationId(),
                        trigger.notificationId(), now, quietEnd);
                outboxMapper.insert(row);
                log.info("邮件入队: outboxId={}, userId={}, category={}, notificationId={}, deferredUntil={}",
                        row.getId(), trigger.recipientId(), trigger.category(), trigger.notificationId(),
                        quietEnd);
            });
        } catch (DuplicateKeyException e) {
            // 同一 notificationId 重复入队：uk_dedupe 挡住，静默吞掉，不发第二封
            log.debug("邮件重复入队，已忽略: notificationId={}", trigger.notificationId());
        }
    }

    @Override
    public void enqueueDigest(DigestMailTrigger trigger) {
        if (trigger == null || trigger.recipientId() == null || trigger.digestId() == null) {
            return;
        }
        if (!preferenceService.isEnabled(trigger.recipientId(), MailCategory.DIGEST)) {
            return;
        }
        // 目录查询是跨服务 Feign：必须在事务外
        MailUserView user = userDirectory.findById(trigger.recipientId()).orElse(null);
        if (user == null || user.getEmail() == null || user.getEmail().isBlank()) {
            return;
        }
        // 抑制闸：与普通通知同口径（DIGEST 属偏好类）
        if (suppressionService.isSuppressed(user.getEmail())) {
            log.info("摘要邮件抑制命中，跳过入队: userId={}", trigger.recipientId());
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (!mailRateLimiter.tryAcquire(trigger.recipientId(), "hourly",
                properties.getHourlyLimit(), Duration.ofHours(1))) {
            log.debug("邮件小时限流: userId={}, category={}", trigger.recipientId(), MailCategory.DIGEST);
            return;
        }
        // 摘要邮件同样受免打扰约束：窗口内延迟到窗口结束
        LocalDateTime quietEnd = preferenceService.quietEndFor(trigger.recipientId(), now).orElse(null);

        String link = properties.getBaseUrl() + "/notifications/digests/" + trigger.digestId();

        try {
            transactionTemplate.executeWithoutResult(status -> {
                String token = unsubscribeService.issue(trigger.recipientId(), MailCategory.DIGEST).getToken();
                String unsubscribeUrl = properties.getBaseUrl() + "/unsubscribe?token=" + token;
                String oneClickUrl = properties.getApiBaseUrl() + "/api/emails/one-click-unsubscribe?token=" + token;
                MailTemplates.RenderedMail rendered = MailTemplates.digest(
                        user.displayNickname(), trigger.frequencyLabel(), trigger.periodStart(),
                        trigger.periodEnd(), trigger.notificationCount(), trigger.actorCount(),
                        trigger.groupCount(), trigger.groups(), link, unsubscribeUrl,
                        properties.getBaseUrl() + "/settings/email", properties.getBaseUrl());
                EmailOutbox row = build(trigger.recipientId(), user.getEmail(), MailCategory.DIGEST,
                        rendered, unsubscribeUrl, oneClickUrl, "D:" + trigger.digestId(),
                        trigger.notificationId(), now, quietEnd);
                outboxMapper.insert(row);
                log.info("摘要邮件入队: outboxId={}, userId={}, digestId={}, deferredUntil={}",
                        row.getId(), trigger.recipientId(), trigger.digestId(), quietEnd);
            });
        } catch (DuplicateKeyException e) {
            // 同一 digestId 重复入队：uk_dedupe 挡住，静默吞掉，不发第二封
            log.debug("摘要邮件重复入队，已忽略: digestId={}", trigger.digestId());
        }
    }

    @Override
    public void enqueueTest(Long userId) {
        // 目录查询是跨服务 Feign：必须在事务外
        MailUserView user = userDirectory.findById(userId).orElse(null);
        if (user == null || user.getEmail() == null || user.getEmail().isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请先填写邮箱");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        boolean allowed = mailRateLimiter.tryAcquireAll(userId, List.of(
                new MailRateLimiter.Dimension("test", 1, Duration.ofMinutes(1)),
                new MailRateLimiter.Dimension("hourly", properties.getHourlyLimit(), Duration.ofHours(1))
        ));
        if (!allowed) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "邮件发送过于频繁，请稍后再试");
        }
        MailTemplates.RenderedMail rendered = MailTemplates.test(user.displayNickname(),
                properties.getBaseUrl() + "/settings/email");
        // 测试邮件是用户显式动作，不受免打扰约束
        transactionTemplate.executeWithoutResult(status -> {
            EmailOutbox row = build(userId, user.getEmail(), MailCategory.TEST, rendered, null,
                    null, "T:" + userId + ":" + UUID.randomUUID(), null, now, null);
            outboxMapper.insert(row);
            log.info("测试邮件入队: outboxId={}, userId={}", row.getId(), userId);
        });
    }

    // ===== 内部 =====

    private static EmailOutbox build(Long userId, String email, MailCategory category,
                                     MailTemplates.RenderedMail rendered, String unsubscribeUrl,
                                     String oneClickUrl, String dedupeKey, Long notificationId,
                                     LocalDateTime now, LocalDateTime quietEnd) {
        EmailOutbox row = new EmailOutbox();
        row.setUserId(userId);
        row.setToEmail(email);
        row.setCategory(category.name());
        row.setTemplateCode(category.name());
        row.setSubject(rendered.subject());
        row.setBodyText(rendered.text());
        row.setBodyHtml(rendered.html());
        row.setUnsubscribeUrl(unsubscribeUrl);
        row.setOneClickUrl(oneClickUrl);
        row.setStatus(MailStatus.PENDING);
        row.setAttempts(0);
        // 免打扰窗口内：入队即延期到窗口结束；deferred_until 与重试退避区分
        row.setNextAttemptAt(quietEnd == null ? now : quietEnd);
        row.setDeferredUntil(quietEnd);
        row.setDedupeKey(dedupeKey);
        row.setNotificationId(notificationId);
        return row;
    }

    private static String normalizePath(String path) {
        if (path == null || path.isBlank()) {
            return "/notifications";
        }
        return path.startsWith("/") ? path : "/" + path;
    }
}
