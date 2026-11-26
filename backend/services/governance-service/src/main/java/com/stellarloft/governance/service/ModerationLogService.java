package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.governance.vo.AdminLogItem;

/**
 * 治理审计日志。
 *
 * <p>写入必须与业务动作处于同一事务（调用方方法上的 @Transactional 会传播进来）：
 * 写日志失败则动作回滚，严格审计优先。日志只增不改，不提供更新与删除。
 *
 * <p>写入能力由 {@link AuditRecorder} 承载，供 account / announcement / content.admin 等
 * 跨候选调用方只依赖契约层；本接口只额外提供后台分页。
 */
public interface ModerationLogService extends AuditRecorder {

    /** 写一条 PENDING 审计，返回行 ID；由 {@code ModerationAuditTemplate} 在短事务中调用 */
    Long begin(Long operatorId, String action, String targetType, Long targetId, String detail);

    /** 远端动作成功：PENDING → SUCCESS */
    void markSuccess(Long id);

    /** 远端动作失败：PENDING → FAILED */
    void markFailed(Long id, String error);

    /** 对账：滞留 PENDING → UNKNOWN */
    void markUnknown(Long id, String error);

    /**
     * 日志分页（仅 ADMIN）：按时间倒序。
     *
     * @param action     类别（REPORT / CONTENT / USER）或精确动作名；空 / ALL 不过滤
     * @param operatorId 操作人过滤（可空）
     */
    PageResult<AdminLogItem> adminPage(String action, Long operatorId, int page, int pageSize);
}
