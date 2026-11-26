package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.dto.ReportCreateRequest;
import com.stellarloft.governance.vo.ReportCreatedResponse;
import com.stellarloft.governance.vo.ReportItem;
import com.stellarloft.governance.dto.ResolveReportRequest;

/**
 * 举报服务：用户侧提交与查询 + 管理侧队列与处理。
 *
 * <p>处理举报<b>不自动处置内容</b>：处置是独立动作（前端在举报行提供快捷入口），避免误删。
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
     * 同事务写审计日志，提交后异步通知举报人。
     */
    AdminReportItem resolve(Long operatorId, Long reportId, ResolveReportRequest request);
}
