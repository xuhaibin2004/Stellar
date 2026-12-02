package com.stellarloft.notification.listener;

import com.stellarloft.mail.api.DigestMailGroupDto;
import com.stellarloft.mail.api.DigestMailTriggerDto;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.notification.event.DigestGeneratedEvent;
import com.stellarloft.notification.domain.service.DigestFrequency;
import com.stellarloft.notification.map.NotificationEmailMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/**
 * 摘要邮件监听器：在摘要事务提交后（AFTER_COMMIT）异步入队邮件。
 *
 * <p>邮件是附加通道；异常自行 catch 记录日志，绝不向外冒出或影响站内业务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DigestMailListener {

    private final NotificationMailClient notificationMailClient;

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDigestGenerated(DigestGeneratedEvent event) {
        if (event == null) {
            return;
        }
        try {
            List<DigestMailGroupDto> groups = event.groups().stream()
                    .map(group -> new DigestMailGroupDto(
                            group.groupKey().label(),
                            group.itemCount(),
                            group.sampleContent(),
                            NotificationEmailMapper.linkPathOf(group)))
                    .toList();
            notificationMailClient.enqueueDigest(new DigestMailTriggerDto(
                    event.userId(),
                    event.digestId(),
                    event.notificationId(),
                    event.frequency() == DigestFrequency.WEEKLY ? "每周" : "每日",
                    event.periodStart(),
                    event.periodEnd(),
                    event.notificationCount(),
                    event.actorCount(),
                    event.groupCount(),
                    groups));
        } catch (Exception e) {
            // 摘要已提交，邮件是附加通道；失败只记 ID，不影响站内摘要
            log.warn("摘要邮件入队失败: digestId={}, userId={}", event.digestId(), event.userId(), e);
        }
    }
}