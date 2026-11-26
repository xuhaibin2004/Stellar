package com.stellarloft.moderation.api;


/**
 * 治理审计写入契约。
 *
 * <p>account / announcement / content.admin 的敏感动作要写治理审计，但不应依赖
 * {@code ModerationLogService}（它还带后台分页查询）。本接口只暴露写入方法，实现与
 * {@code ModerationLogService#record} 是同一个方法体。
 *
 * <p>写入必须与业务动作<b>同事务</b>：本接口不声明 {@code @Transactional}，由调用方事务承载；
 * 写日志失败则业务动作回滚（严格审计优先）。
 */
public interface AuditRecorder {

    /**
     * 记录一次治理动作。
     *
     * @param operatorId 操作者用户 ID
     * @param action     {@link ModerationAction} 常量
     * @param targetType {@link ReportTargetType} 常量
     * @param targetId   目标 ID
     * @param detail     备注（截断到 500，可空）
     */
    void record(Long operatorId, String action, String targetType, Long targetId, String detail);
}
