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

    /**
     * 摘要分组条款。
     *
     * @param linkPath 分组样本的站内相对跳转路径（/ 开头），由通知服务统一生成；可为 null 表示无直达链接
     */
    public record GroupItem(
            String label,
            int count,
            String sampleContent,
            String linkPath
    ) {

        /** 兼容旧 3 参签名：无分组直达链接。 */
        public GroupItem(String label, int count, String sampleContent) {
            this(label, count, sampleContent, null);
        }
    }
}
