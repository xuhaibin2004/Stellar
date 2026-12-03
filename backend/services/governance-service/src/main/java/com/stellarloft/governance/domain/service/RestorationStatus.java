package com.stellarloft.governance.domain.service;

/**
 * 联动恢复结果（t_appeal.restoration_status）。驳回固定写 {@link #NONE}。
 */
public final class RestorationStatus {

    /** 未触发任何联动恢复（驳回 / 尚未审理） */
    public static final String NONE = "NONE";

    /** 本次申诉通过后由系统完成了恢复 */
    public static final String RESTORED = "RESTORED";

    /** 审理时目标已处于恢复态（到期自动解封 / 已被他人恢复），无需重复动作 */
    public static final String ALREADY_RESTORED = "ALREADY_RESTORED";

    /** 无法自动恢复，需人工核对（内容已物理清理 / 内容删除类申诉） */
    public static final String MANUAL_REQUIRED = "MANUAL_REQUIRED";

    /** 联动恢复失败（审计已标 FAILED，工单退回 PENDING 待重试） */
    public static final String FAILED = "FAILED";

    private RestorationStatus() {
    }
}
