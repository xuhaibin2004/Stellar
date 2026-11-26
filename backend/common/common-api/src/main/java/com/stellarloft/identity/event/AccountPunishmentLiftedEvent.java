package com.stellarloft.identity.event;

import java.time.LocalDateTime;

/**
 * 账号限制解除事件（封禁 / 禁言被解除，用于站内通知）。
 *
 * <p>与 {@code com.stellarloft.governance.event.AccountPunishedEvent} 配对：那个是「被处罚」，
 * 这个是「被解除」。当前唯一的发布方是 identity 的 {@code UserPunishmentExpiryService}（到期自动解除），
 * 但 {@code automatic=false} 的分支已经预留——若产品后续要求「管理员手动解封也通知」，
 * 只需在手动路径发布同一事件，消费端零改动。
 *
 * <p>零框架依赖（受 {@code ApiPurityTest} 约束）：纯 JDK record，不加任何注解。
 *
 * @param recipientId 被解除限制的用户 ID
 * @param unban       true=解封，false=解除禁言
 * @param automatic   true=到期自动解除，false=管理员手动解除
 * @param liftedAt    解除时间
 */
public record AccountPunishmentLiftedEvent(
        Long recipientId,
        boolean unban,
        boolean automatic,
        LocalDateTime liftedAt
) {
}
