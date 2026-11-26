package com.stellarloft.mail.api;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 内部接口 I4：定时摘要邮件入队请求。
 */
public record InternalDigestMailTriggerRequest(
        Long recipientId,
        Long digestId,
        Long notificationId,
        String frequencyLabel,
        LocalDateTime periodStart,
        LocalDateTime periodEnd,
        int notificationCount,
        int actorCount,
        int groupCount,
        List<GroupItem> groups
) {

    public InternalDigestMailTriggerRequest {
        groups = groups == null ? null : List.copyOf(groups);
    }

    /** 摘要分组条款 */
    public record GroupItem(
            String label,
            int count,
            String sampleContent
    ) {
    }
}
