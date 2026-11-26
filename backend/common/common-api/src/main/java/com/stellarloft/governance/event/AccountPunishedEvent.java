package com.stellarloft.governance.event;

import java.time.LocalDateTime;

/**
 * 账号被处罚事件（事务提交后异步通知被处罚用户）。
 *
 * <p>只在封禁与禁言时发布；<b>管理员手动</b>解封 / 解除禁言不发通知（与提示词 7.6 一致）。
 *
 * <p>与「到期自动解除」区分清楚：封禁 / 禁言到期后由 identity 的 {@code UserPunishmentExpiryJob}
 * 自动恢复，那条链路发布的是 {@link com.stellarloft.identity.event.AccountPunishmentLiftedEvent}
 * （{@code automatic=true}），不走本事件——因为发布方在 identity，且需要携带「是否自动」的语义。
 *
 * @param recipientId 被处罚用户
 * @param actorId     操作人
 * @param banned      true=封禁，false=禁言
 * @param until       到期时间；null 表示永久封禁
 * @param reason      处罚原因（文案快照）
 */
public record AccountPunishedEvent(
        Long recipientId,
        Long actorId,
        boolean banned,
        LocalDateTime until,
        String reason
) {
}