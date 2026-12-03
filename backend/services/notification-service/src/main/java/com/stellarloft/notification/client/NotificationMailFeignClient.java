package com.stellarloft.notification.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.DigestMailTriggerDto;
import com.stellarloft.mail.api.InternalDigestMailTriggerRequest;
import com.stellarloft.mail.api.InternalMailTriggerRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.api.MailTriggerDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Supplier;

/**
 * {@link NotificationMailClient} 的 Feign 实现（对接 stellar-mail I3 / I4）。
 *
 * <p>保留 fail-open 降级语义：邮件只是站内通知 / 摘要的附加投递通道，
 * 邮件服务不可用时只记录 ID 级 WARN 日志，绝不阻塞主流程。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationMailFeignClient implements NotificationMailClient {

    private final NotificationMailFeignApi mailFeignApi;

    @Override
    public void enqueue(MailTriggerDto trigger) {
        if (trigger == null || trigger.recipientId() == null || trigger.category() == null) {
            return;
        }
        InternalMailTriggerRequest request = new InternalMailTriggerRequest(
                trigger.recipientId(),
                trigger.category().name(),
                trigger.notificationId(),
                trigger.content(),
                trigger.linkPath());
        runSafely("NOTIFICATION_MAIL", trigger.recipientId(), trigger.notificationId(),
                () -> mailFeignApi.enqueueNotification(request));
    }

    @Override
    public void enqueueDigest(DigestMailTriggerDto trigger) {
        if (trigger == null || trigger.recipientId() == null) {
            return;
        }
        List<InternalDigestMailTriggerRequest.GroupItem> groups = trigger.groups().stream()
                .map(g -> new InternalDigestMailTriggerRequest.GroupItem(
                        g.label(), g.count(), g.sampleContent(), g.linkPath()))
                .toList();
        InternalDigestMailTriggerRequest request = new InternalDigestMailTriggerRequest(
                trigger.recipientId(),
                trigger.digestId(),
                trigger.notificationId(),
                trigger.frequencyLabel(),
                trigger.periodStart(),
                trigger.periodEnd(),
                trigger.notificationCount(),
                trigger.actorCount(),
                trigger.groupCount(),
                groups);
        runSafely("DIGEST_MAIL", trigger.recipientId(), trigger.digestId(),
                () -> mailFeignApi.enqueueDigest(request));
    }

    @Override
    public MailEnqueueResult sendAccountNotice(AccountNoticeMailRequest request) {
        if (request == null || request.userId() == null) {
            return null;
        }
        try {
            ApiResponse<MailEnqueueResult> response = mailFeignApi.sendAccountNotice(request);
            if (response == null || response.code() != 0) {
                log.warn("stellar-mail I2 账号通知入队失败（fail-open 降级）: noticeType={}, userId={}, code={}",
                        request.noticeType(), request.userId(), response == null ? -1 : response.code());
                return null;
            }
            return response.data();
        } catch (Exception e) {
            log.warn("stellar-mail I2 账号通知不可用（fail-open 降级）: noticeType={}, userId={}, err={}",
                    request.noticeType(), request.userId(), e.getClass().getSimpleName());
            return null;
        }
    }

    private void runSafely(String op, Long recipientId, Long refId, Supplier<ApiResponse<Void>> call) {
        try {
            ApiResponse<Void> response = call.get();
            if (response != null && response.code() != 0) {
                log.warn("stellar-mail 内部调用返回非零业务码（fail-open 降级）: op={}, recipientId={}, refId={}, code={}",
                        op, recipientId, refId, response.code());
            }
        } catch (Exception e) {
            log.warn("stellar-mail 内部调用不可用（fail-open 降级）: op={}, recipientId={}, refId={}, err={}",
                    op, recipientId, refId, e.getClass().getSimpleName());
        }
    }
}
