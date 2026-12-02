package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchResolveReportRequest;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.dto.ReportCreateRequest;
import com.stellarloft.governance.vo.ReportCreatedResponse;
import com.stellarloft.governance.vo.ReportItem;
import com.stellarloft.governance.dto.ResolveReportRequest;

/**
 * 举报服务：用户侧提交与查询 + 管理侧队列与处理。
 *
 * <p>处理举报<b>可选联动</b>：targetAction 目标处置 + 同目标 PENDING 举报自动收敛
 * （convergeSameTarget 默认 true）；管理员直接隐藏 / 删除内容后经
 * {@link #convergeByTargetModeration} 联动收敛（治理运营轮次新增）。
 */
public interface ReportService {

    /**
     * 提交举报（需登录）。
     *
     * @throws com.stellarloft.common.api.BizException 参数/枚举非法或举报自己 10001；
     *                                                  目标不可见/不存在 20004；
     *                                                  已有待处理举报 20006；1 小时超 20 条 30002
     */
    ReportCreatedResponse create(Long reporterId, ReportCreateRequest request);

    /** 我的举报（仅本人），按提交时间倒序 */
    PageResult<ReportItem> pageMine(Long reporterId, int page, int pageSize);

    /**
     * 审核队列：status=PENDING|ACCEPTED|REJECTED|ALL（默认 PENDING），targetType 可选；
     * 按提交时间<b>升序</b>（先到先审）。
     */
    PageResult<AdminReportItem> adminPage(String status, String targetType, int page, int pageSize);

    /** 后台单条举报详情；不存在 20004 */
    AdminReportItem getAdminItem(Long reportId);

    /**
     * 处理举报（受理 / 驳回）：仅 PENDING 可处理，已处理 → 20005。
     * 可选 targetAction 目标处置（仅 ACCEPTED 生效）；convergeSameTarget 默认 true 时
     * 同目标其余 PENDING 工单一并收敛并逐个发
     * {@link com.stellarloft.governance.event.ReportResolvedEvent}。
     * 同事务写审计日志，提交后异步通知举报人。
     */
    AdminReportItem resolve(Long operatorId, Long reportId, ResolveReportRequest request);

    /**
     * 同目标关联举报自动收敛（治理运营轮次新增）：管理员直接隐藏 / 删除内容后联动调用。
     * 将指向该目标的全部 PENDING 工单置为 ACCEPTED（handled_by=operatorId，
     * handle_note=「目标内容已被管理员处置，关联举报自动受理收敛」(+reason)），
     * 写 REPORT_AUTO_CONVERGE 审计（target_type=内容目标类型），并逐条发 ReportResolvedEvent(true)。
     *
     * @return 收敛的工单数（0 表示无待审工单，不写审计）
     */
    int convergeByTargetModeration(Long operatorId, String targetType, Long targetId, String reason);

    /**
     * 批量处理举报（治理运营轮次新增）：≤50 条，整批统一 ACCEPTED / REJECTED。
     * 批内前序工单的自动收敛覆盖后项时，后项记 outcome=CONVERGED（success=true，convergedByReportId）
     * 而非 409，且不重复写审计与通知；被批外并发抢先的（20005）记 CONFLICT。
     */
    BatchOperationResponse batchResolve(Long operatorId, BatchResolveReportRequest request);
}
