package com.stellarloft.content.vo;

/**
 * 申诉通过后恢复发布（{@code REJECTED -> PUBLISHED}）的执行结果。
 *
 * <p>幂等语义：目标已是 {@code PUBLISHED} 时返回 {@link #ALREADY_RESTORED}（不报错、不重复计数/发声望）；
 * 本次真正从 {@code REJECTED} 恢复为 {@code PUBLISHED} 时返回 {@link #RESTORED}。
 * 其余状态（DRAFT / PENDING / HIDDEN 等）直接抛 {@code STATE_NOT_ALLOWED}，不会走到这个枚举。
 *
 * <p>governance-service（Phase 3）据此决定写入 {@code t_appeal.restoration_status} 的取值；
 * 跨服务 RPC 边界上 {@link com.stellarloft.moderation.api.ModerationTargetHandler#approveRejected}
 * 仍只返回 {@code AdminTargetRef}——governance 侧应在调用前自行通过 adminRef/snapshot 判断原状态，
 * 不要依赖这个枚举跨网络传递。
 */
public enum AppealRestoreOutcome {

    /** 本次调用把内容从 REJECTED 恢复为 PUBLISHED，计数已按 approveReview 口径补增一次 */
    RESTORED,

    /** 目标已经是 PUBLISHED（此前已被恢复过），本次调用未产生任何副作用 */
    ALREADY_RESTORED
}
