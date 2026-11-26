package com.stellarloft.notification.event;

import com.stellarloft.notification.domain.service.DigestFrequency;
import com.stellarloft.notification.domain.service.DigestGroup;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知摘要生成完成事件（在定时调度成功新建摘要后发布）。
 */
public record DigestGeneratedEvent(
        Long userId,
        Long digestId,
        Long notificationId,        // DIGEST 站内通知 ID；极端情况下可为 null
        DigestFrequency frequency,
        LocalDateTime periodStart,
        LocalDateTime periodEnd,
        int notificationCount,
        int actorCount,
        int groupCount,
        List<DigestGroup> groups) {

    public DigestGeneratedEvent {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }
}