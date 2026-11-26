package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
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
     * @throws com.stellarloft.common.api.BizException 审自己 10001；越权 10004；非 PENDING 20005
     */
    ModerationResultResponse approve(String targetType, Long targetId, Long operatorId, String operatorRole, String note);

    /**
     * 审核驳回：note 必填 1-255 字，写回 review_note（作者可见）。
     *
     * @throws com.stellarloft.common.api.BizException 备注 10001；审自己 10001；越权 10004；非 PENDING 20005
     */
    ModerationResultResponse reject(String targetType, Long targetId, Long operatorId, String operatorRole, String note);
}
