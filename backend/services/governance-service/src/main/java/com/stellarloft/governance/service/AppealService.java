package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.AppealCreateRequest;
import com.stellarloft.governance.dto.BanAppealCreateRequest;
import com.stellarloft.governance.dto.BanAppealStatusRequest;
import com.stellarloft.governance.dto.ResolveAppealRequest;
import com.stellarloft.governance.vo.AdminAppealDetailResponse;
import com.stellarloft.governance.vo.AdminAppealItem;
import com.stellarloft.governance.vo.AppealCountsResponse;
import com.stellarloft.governance.vo.AppealCreatedResponse;
import com.stellarloft.governance.vo.AppealDetailResponse;
import com.stellarloft.governance.vo.AppealItem;

import java.util.List;

/**
 * 用户申诉服务：提交 / 查询 / 撤回 / 审理 / 注销收敛。
 *
 * <p>事务边界铁律（见设计 §5）：所有跨服务 Feign 调用一律在本地写事务<b>之外</b>；
 * 写事务只做「条件更新 + 审计 + Outbox 事件」，绝不把网络 IO 挂在行锁上。
 *
 * <p>错误码约定：
 * <ul>
 *   <li>{@code 400/10001} 参数不合法（申诉类型 / 目标类型 / 理由长度 / 举证越界 / 无删除记录）；</li>
 *   <li>{@code 401/10002} 封禁申诉凭证错误（identity 透传）；</li>
 *   <li>{@code 403/10004} 只能申诉自己的内容 / 无审理权限 / 禁止自审 / 原处置人回避；</li>
 *   <li>{@code 404/20004} 申诉不存在（含非本人，防 ID 遍历）；</li>
 *   <li>{@code 409/20005} 状态不允许（已在途 / 30 天上限 / 未处于被处置态 / 已处理）；</li>
 *   <li>{@code 429/30002} 频控；{@code 500/50000} 联动恢复失败（工单已退回待审）。</li>
 * </ul>
 */
public interface AppealService {

    /**
     * 登录态提交（{@code USER_MUTE} / {@code CONTENT_*} 四类）。
     *
     * @throws com.stellarloft.common.api.BizException 10001 / 10004 / 20005 / 30002
     */
    AppealCreatedResponse create(Long applicantId, AppealCreateRequest request);

    /**
     * 无登录态封禁申诉提交（凭证核验 + 限流 + 频控）。
     *
     * @throws com.stellarloft.common.api.BizException 10002 凭证错误；30002 限流；
     *                                                   20005 账号未处于封禁状态
     */
    AppealCreatedResponse createBanAppeal(String clientIp, String userAgent, BanAppealCreateRequest request);

    /**
     * 无登录态查询最近 5 条封禁申诉进度（按提交时间倒序）。
     *
     * <p>前端轮询间隔必须 ≥ 60 秒：与提交入口共用 identity 的 {@code ban-verify-account:} 桶。
     */
    List<AppealItem> listBanAppeals(String clientIp, String userAgent, BanAppealStatusRequest request);

    /** 我的申诉分页（提交时间倒序） */
    PageResult<AppealItem> pageMine(Long applicantId, String status, String appealType, int page, int pageSize);

    /**
     * 单条详情（仅本人）。
     *
     * @throws com.stellarloft.common.api.BizException 20004 不存在或非本人（不区分，防 ID 遍历）
     */
    AppealDetailResponse getMine(Long applicantId, Long appealId);

    /**
     * 撤回（仅本人 PENDING）。
     *
     * @throws com.stellarloft.common.api.BizException 20004 非本人；20005 非待处理态
     */
    AppealItem withdraw(Long applicantId, Long appealId);

    /** 后台角标：待审总数 + 按类型分组的待审数 */
    AppealCountsResponse counts();

    /** 后台队列分页（status 默认 PENDING，ALL 不过滤；先到先审，按提交时间升序） */
    PageResult<AdminAppealItem> adminPage(String status, String appealType, String targetType,
                                          Long applicantId, int page, int pageSize);

    /** 后台详情（含原治理动作快照与两个诚实标记） */
    AdminAppealDetailResponse getAdminItem(Long appealId);

    /**
     * 审理（APPROVE 联动恢复 / REJECT 单步驳回）。
     *
     * @throws com.stellarloft.common.api.BizException 10001 / 10004 / 20004 / 20005 / 50000
     */
    AdminAppealItem resolve(Long operatorId, Long appealId, ResolveAppealRequest request);

    /** 注销收敛：本人所有 PENDING / PROCESSING → WITHDRAWN，返回受影响行数（幂等） */
    int purgeUserPendingAppeals(Long userId);
}
