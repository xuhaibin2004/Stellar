package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.governance.dto.AdminLogQuery;
import com.stellarloft.governance.vo.AdminLogItem;

import java.util.List;

/**
 * 治理审计日志。
 *
 * <p>写入必须与业务动作处于同一事务（调用方方法上的 @Transactional 会传播进来）：
 * 写日志失败则动作回滚，严格审计优先。日志只增不改，不提供更新与删除。
 *
 * <p>写入能力由 {@link AuditRecorder} 承载，供 account / announcement / content.admin 等
 * 跨候选调用方只依赖契约层；本接口额外提供后台分页与流式导出支撑。
 */
public interface ModerationLogService extends AuditRecorder {

    /** 写一条 PENDING 审计，返回行 ID；由 {@code ModerationAuditTemplate} 在短事务中调用 */
    Long begin(Long operatorId, String action, String targetType, Long targetId, String detail);

    /** 远端动作成功：PENDING → SUCCESS */
    void markSuccess(Long id);

    /**
     * 远端动作成功：PENDING → SUCCESS，同一条 UPDATE 落最终文案 detail。
     *
     * <p>用于审计文案依赖远端结果的动作（如人工调分：PENDING 阶段只有名义值，
     * 成功后才知道实际 applied 值）；{@code ModerationAuditTemplate} 在短事务中调用。
     */
    void markSuccess(Long id, String detail);

    /** 远端动作失败：PENDING → FAILED */
    void markFailed(Long id, String error);

    /** 对账：滞留 PENDING → UNKNOWN */
    void markUnknown(Long id, String error);

    /**
     * 日志分页（仅 ADMIN）：按时间倒序。
     *
     * @param query 已校验的筛选参数（action / operatorId / targetType / targetId / status / from..to）
     */
    PageResult<AdminLogItem> adminPage(AdminLogQuery query, int page, int pageSize);

    /**
     * 导出命中行数（只读短查询）：导出时间窗在此规范化——未传 from/to 默认近 30 天，
     * 跨度超过 90 天抛 400/10001，防全表导出拖垮数据库。
     */
    long countForExport(AdminLogQuery query);

    /**
     * 导出游标批查（只读短事务）：{@code id < lastIdExclusive + ORDER BY id DESC + LIMIT limit}。
     * 每批独立调用，调用方逐批写出并 flush，禁止一次性装下全量行。
     */
    List<AdminLogItem> exportBatch(AdminLogQuery query, Long lastIdExclusive, int limit);

    /**
     * 导出取证审计（{@code ADMIN_LOG_EXPORT}，target_type=LOG）。
     *
     * <p>必须 {@code REQUIRES_NEW} 开独立非只读短事务：GET 请求线程默认路由只读池
     * （{@code ReadWriteDataSourceConfiguration}），不开写事务的 INSERT 会打在从库上直接失败。
     * 由 Controller 在流式响应开始前经代理调用，绝不在本实现类内部自调用。
     */
    void recordExportAudit(Long operatorId, String detail);
}
