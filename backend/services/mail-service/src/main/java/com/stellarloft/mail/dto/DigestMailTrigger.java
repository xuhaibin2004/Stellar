package com.stellarloft.mail.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 邮件摘要触发载荷（中性 DTO，mail 模块不 import notification 模块）。
 */
public record DigestMailTrigger(
        Long recipientId,
        Long digestId,
        Long notificationId,       // 可为 null；仅用于 outbox 追溯
        String frequencyLabel,     // "每日" / "每周"
        LocalDateTime periodStart,
        LocalDateTime periodEnd,
        int notificationCount,
        int actorCount,
        int groupCount,
        List<DigestMailGroup> groups) {

    public DigestMailTrigger {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }
}