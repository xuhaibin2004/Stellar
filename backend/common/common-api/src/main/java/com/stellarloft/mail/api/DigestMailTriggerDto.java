package com.stellarloft.mail.api;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 定时摘要邮件入队防腐层传输对象（core 域 → 邮件客户端门面）。
 */
public record DigestMailTriggerDto(
        Long recipientId,
        Long digestId,
        Long notificationId,
        String frequencyLabel,
        LocalDateTime periodStart,
        LocalDateTime periodEnd,
        int notificationCount,
        int actorCount,
        int groupCount,
        List<DigestMailGroupDto> groups
) {

    public DigestMailTriggerDto {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }
}