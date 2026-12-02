package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchReviewRequest;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.vo.ReviewQueueItem;

/**
 * 先审后发的审核编排（审核运营轮次新增）。
 *
 * <p>moderation 不注入 content / qa 的 Mapper：队列分页与状态流转都通过
 * PostService / QuestionService / AnswerService 在切片 B 新增的
 * {@code reviewPage / countPendingReview / approveReview / rejectReview} 协作；
 * 本服务负责 targetType 分派、审核者角色校验、同事务审计与 AFTER_COMMIT 通知。
 */
public interface ReviewService {

    /** 三个队列的待审数量（含 total） */
    ReviewCounts counts();

    /**
     * 待审队列分页：targetType 必填 POST / QUESTION / ANSWER（大小写不敏感），按提交时间升序。
     *
     * @throws com.stellarloft.common.api.BizException 非法 targetType 10001
     */
    PageResult<ReviewQueueItem> page(String targetType, int page, int pageSize);

    /**
     * 审核通过：仅 PENDING（模块方法内再兜一次 20005）。
     * 版主只能审核 USER 作者的内容（ADMIN 不受限）；不能审核自己提交的内容。
     *
     * <p>操作者权限一律以 identity 的实时查库结果为准，<b>不接受调用方传入的角色</b>：
     * JWT 里的 role 最长会陈旧一个 access token 生命周期。
     *
     * @throws com.stellarloft.common.api.BizException 无审核权限 / 非活跃 10004；审自己 10001；非 PENDING 20005
     */
    ModerationResultResponse approve(String targetType, Long targetId, Long operatorId, String note);

    /**
     * 审核驳回：note 必填 1-255 字，写回 review_note（作者可见）。
     *
     * @throws com.stellarloft.common.api.BizException 无审核权限 / 非活跃 10004；备注 10001；审自己 10001；非 PENDING 20005
     */
    ModerationResultResponse reject(String targetType, Long targetId, Long operatorId, String note);

    /**
     * 批量审核（治理运营轮次新增）：≤50 个 POST / QUESTION / ANSWER 目标一次提交。
     *
     * <p>架构（文档 7.1）：O(1) 批量预检（一次实时操作者校验 + 每类型一次批量 adminRefs + 全批一次
     * fail-closed 批量角色查询，禁止 findBriefs）→ 确定性排序（targetType 分组、组内 targetId ASC）
     * → 逐条独立复用 ModerationAuditTemplate 短事务。单项失败（自审 / 越权 / 已被抢先 409 / 目标 404）
     * 只记该项 FAILED/CONFLICT 结果，绝不中断同批其它项；每条动作均落 t_moderation_log。
     *
     * <p>操作者本身无审核权限（被降级 / 停用 / 已注销）时整单 403，不执行任何一项、不写审计。
     */
    BatchOperationResponse batchReview(Long operatorId, BatchReviewRequest request);
}
