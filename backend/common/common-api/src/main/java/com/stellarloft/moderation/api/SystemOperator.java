package com.stellarloft.moderation.api;

/**
 * 「系统自动」操作人的约定身份。
 *
 * <p>背景：{@code t_moderation_log.operator_id} 建表为 {@code BIGINT NOT NULL} 且没有外键，
 * 而到期自动解封 / 解禁必须留下审计痕迹（{@code USER_AUTO_UNBAN} / {@code USER_AUTO_UNMUTE}）。
 * 两个可选方案：
 * <ol>
 *   <li>把 {@code operator_id} 改成可空——需要迁移 + 改 {@code InternalModerationController} 判空
 *       + 改后台参数语义 + 改前端 null 渲染，成本高；</li>
 *   <li>约定一个虚拟 ID 表示系统——零 DDL、向后兼容，展示层把它渲染成「系统自动」。</li>
 * </ol>
 * 这里采用方案 2。写入侧（identity 的到期任务）与展示/筛选侧（governance 的操作日志）
 * 都引用本常量，避免「写 0、筛 1」这类漂移。
 *
 * <p>零框架依赖（受 {@code ApiPurityTest} 约束）。
 */
public final class SystemOperator {

    /** 系统操作人的虚拟用户 ID */
    public static final long ID = 0L;

    /** 后台展示用的固定昵称 */
    public static final String DISPLAY_NAME = "系统自动";

    private SystemOperator() {
    }

    /** 是否为系统操作人（null 视为非系统） */
    public static boolean isSystem(Long operatorId) {
        return operatorId != null && operatorId == ID;
    }
}
