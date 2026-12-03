package com.stellarloft.governance.domain.service;

/**
 * 申诉工单状态（t_appeal.status）。用常量 + 静态校验而不是 enum：库里存字符串，
 * 队列查询要额外接受 {@link #ALL}（不过滤），而 enum 反序列化失败会被兜底成「请求体格式错误」。
 *
 * <pre>
 * PENDING  → PROCESSING（审理通过抢占）→ APPROVED
 * PENDING  → REJECTED（单步 CAS，无远端调用）
 * PENDING  → WITHDRAWN（本人撤回）
 * PROCESSING → PENDING（远端联动失败回退 / 超时僵尸回收）
 * </pre>
 */
public final class AppealStatus {

    /** 待审：提交即进入，唯一可被抢占 / 驳回 / 撤回的状态 */
    public static final String PENDING = "PENDING";

    /** 审理中：仅「通过」分支使用，抢占后立即提交事务，远端联动期间不持有任何行锁 */
    public static final String PROCESSING = "PROCESSING";

    /** 已通过（终态） */
    public static final String APPROVED = "APPROVED";

    /** 已驳回（终态） */
    public static final String REJECTED = "REJECTED";

    /** 用户主动撤回（终态） */
    public static final String WITHDRAWN = "WITHDRAWN";

    /** 仅用于查询参数，不落库 */
    public static final String ALL = "ALL";

    private AppealStatus() {
    }

    /** 查询参数白名单：5 个落库态 + ALL */
    public static boolean isQueryValue(String value) {
        return PENDING.equals(value) || PROCESSING.equals(value) || APPROVED.equals(value)
                || REJECTED.equals(value) || WITHDRAWN.equals(value) || ALL.equals(value);
    }

    /** 是否终态（APPROVED / REJECTED / WITHDRAWN）——终态不再流转，且 pending_guard 已释放 */
    public static boolean isTerminal(String value) {
        return APPROVED.equals(value) || REJECTED.equals(value) || WITHDRAWN.equals(value);
    }
}
