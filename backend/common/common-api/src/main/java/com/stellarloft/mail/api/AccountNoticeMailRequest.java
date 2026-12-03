package com.stellarloft.mail.api;

import java.time.LocalDateTime;

/**
 * 内部接口 I2：发送账号安全状态变更通知邮件请求（D2：{@code newEmail} 仅 {@code EMAIL_CHANGED} 需要）。
 *
 * <p>{@code noticeType} 为自由字符串口径，由 mail-service 的 {@code InternalMailController}
 * 按 switch-case 分派到 {@code AccountMailService} 的具体发送方法；本记录只登记契约常量，
 * 具体分派方法由下游服务在后续阶段实现。
 */
public record AccountNoticeMailRequest(
        String noticeType,
        Long userId,
        String toEmail,
        String newEmail,
        LocalDateTime occurredAt,
        String dedupeKey,
        /** 封禁申诉结果：true=通过，false=驳回；其它 noticeType 传 null */
        Boolean appealApproved,
        /** 封禁申诉结果的审理备注（驳回原因）；其它 noticeType 传 null */
        String appealHandleNote
) {

    /**
     * 6 参兼容构造：既有 3 个调用点（identity 的 AccountMailClient ×2、IdentityOutboxHandler）
     * 零改动，申诉相关两个字段为 null，其它 noticeType 的行为完全不变。
     */
    public AccountNoticeMailRequest(String noticeType, Long userId, String toEmail, String newEmail,
                                    LocalDateTime occurredAt, String dedupeKey) {
        this(noticeType, userId, toEmail, newEmail, occurredAt, dedupeKey, null, null);
    }

    /**
     * 封禁申诉结果安全邮件：解决「BANNED 用户申诉被驳回后仍无法登录看站内信」的痛点，
     * 强制走事务性安全邮件通道（{@code transactional=1}、{@code category=SECURITY}）。
     */
    public static final String NOTICE_TYPE_APPEAL_RESOLVED = "APPEAL_RESOLVED";
}