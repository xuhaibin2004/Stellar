package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.AppealRestoreOutcome;
import com.stellarloft.content.dto.AnswerCreateRequest;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.AnswerReviewItem;
import com.stellarloft.content.dto.AnswerUpdateRequest;
import com.stellarloft.content.vo.AnswerView;
import com.stellarloft.common.api.BizException;
import com.stellarloft.content.event.AnswerCreatedEvent;

/**
 * 回答服务：写回答 / 编辑 / 删除 / 采纳 / 列表。
 *
 * <p>关键约束：
 * <ul>
 *   <li>只能回答 PUBLISHED 的问题（草稿/隐藏/已删一律 20004）</li>
 *   <li>采纳只有提问者可以操作，且 accepted_answer_id 与 is_accepted 同事务维护</li>
 *   <li>计数（问题回答数与热度、回答者回答数）与数据变更同一事务，全部原子 SQL</li>
 * </ul>
 */
public interface AnswerService {

    /**
     * 写回答：审核策略命中时落 PENDING（不计 question/user 计数、不发通知）。
     *
     * @throws com.stellarloft.common.api.BizException 问题不存在(20004)/锁定(20005)；校验失败(10001)；账号非 ACTIVE(10005)
     */
    AnswerView create(Long questionId, Long authorId, AnswerCreateRequest request);

    /** 编辑回答（仅作者；非作者 403，不存在 404）：PENDING → 20005；REJECTED → 重新判定 */
    AnswerView update(Long answerId, Long operatorId, AnswerUpdateRequest request);

    /**
     * 删除回答（仅作者）：若该回答已被采纳，同时清空问题的采纳标记与 +50 热度。
     * PUBLISHED/HIDDEN → 问题回答数 -1、热度 -20、回答者回答数 -1；PENDING/REJECTED 只删行。
     */
    void delete(Long answerId, Long operatorId);

    /**
     * 采纳回答（仅提问者）。
     *
     * <p>幂等：已采纳的就是该回答时直接返回当前视图，不重复加 50、不重复通知。
     * 切换采纳：旧回答复位（-50）、新回答标记（+50），热度净变化 0。
     * 待审/未通过的回答不可采纳（20005）。
     *
     * @throws com.stellarloft.common.api.BizException 回答/问题不存在(20004)；非提问者(10004)；回答审核中(20005)
     */
    AnswerView accept(Long answerId, Long operatorId);

    /**
     * 问题下的回答列表（公开口径：仅 PUBLISHED）。
     *
     * @param sort default（采纳置顶 + 得分降序 + 时间升序，第十七轮行为变更）/ oldest / newest
     */
    PageResult<AnswerView> pageByQuestion(Long questionId, int page, int pageSize, String sort);

    /**
     * 问题下的回答列表（带查看者，审核运营轮次新增）：
     * PUBLISHED + 查看者本人的 PENDING/REJECTED（作者自己看得到，带状态与 reviewNote）；
     * viewerId 为空时等价于 pageByQuestion。
     * 排序（第十七轮行为变更）：default = 采纳置顶 + 得分降序 + 时间升序；oldest / newest 不变。
     * 每行带 upvoteCount / downvoteCount / score / myVote（myVote 由一次批量 IN 查询组装，禁 N+1）。
     */
    PageResult<AnswerView> pageByQuestionForViewer(Long questionId, int page, int pageSize, String sort, Long viewerId);

    /**
     * 投票目标摘要（第十七轮新增，只读）：仅 PUBLISHED（隐藏 / 待审 / 未通过 / 已删一律 20004）。
     * 投票可见性校验的唯一入口，AnswerVoteCmdExe 只消费 AnswerRef。
     */
    AnswerRef voteRef(Long answerId);

    // ===== 以下为回答评论轮次新增（只增不改） =====

    /**
     * 公开回答摘要（第十八轮）：仅 PUBLISHED（隐藏 / 待审 / 未通过 / 已删 → 20004）。
     * 回答评论读接口的可见性入口；与 voteRef / reportRef 同一口径。
     */
    AnswerRef publishedRef(Long answerId);

    /** 回答评论计数原子调整（第十八轮）；回答已删除时静默返回，不抛错 */
    void adjustCommentCount(Long answerId, int delta);

    // ===== 以下为治理域轮次新增（只增不改） =====

    /**
     * 举报目标摘要：仅 PUBLISHED（隐藏 / 已删一律 20004）；
     * summary 为正文前 80 字，questionId 作为举报的 context_id。
     */
    AnswerRef reportRef(Long answerId);

    /** 后台治理引用：允许读到 HIDDEN（不存在 / 已删 20004），status 决定删除时的计数口径 */
    AnswerRef adminRef(Long answerId);

    /**
     * 隐藏 / 恢复回答：只允许 PUBLISHED ↔ HIDDEN，其余 20005。
     *
     * <p>计数口径（question.answer_count 是「可见回答数」）：
     * 隐藏 → 问题 answer_count -1、hot_score -20；恢复 → +1 / +20；
     * <b>回答者的 user.answer_count 不变</b>（历史贡献不因可见性变化而抹掉）。
     * 已采纳的回答被隐藏时采纳标记不动（问题仍显示已解决，恢复后该回答重新置顶）。
     */
    void setHidden(Long answerId, boolean hidden);

    /**
     * 管理员删除（跳过作者校验）：
     * 公开态删除 → 问题 answer_count -1、hot -20、用户 answer_count -1；
     * 隐藏态删除 → 问题计数与热度不变（隐藏时已扣），只扣用户 answer_count -1；
     * 待审/未通过删除 → 不动任何计数（从未计入）。
     * 若该回答已被采纳，公开/隐藏态删除都清空 accepted_answer_id 并 -50，避免悬空采纳。
     */
    void moderateDelete(Long answerId);

    // ===== 以下为审核运营轮次新增（只增不改） =====

    /** 待审回答队列：仅 PENDING，按提交时间升序；title 用所属问题标题，excerpt 为回答正文前 120 字 */
    PageResult<AnswerReviewItem> reviewPage(int page, int pageSize);

    /** 待审回答数量 */
    int countPendingReview();

    /**
     * 审核通过：仅 PENDING；转 PUBLISHED + reviewed_at + 清 review_note，
     * question.answer_count +1（含 hot +20）+ user.answer_count +1，并发出 AnswerCreatedEvent
     * （提问者收 ANSWER_QUESTION 通知；问题已锁定不影响通过，锁定只拦新提交）。非 PENDING → 20005。
     */
    void approveReview(Long answerId);

    /**
     * 审核驳回：仅 PENDING；转 REJECTED + review_note（必填 1-255）+ reviewed_at，不动计数。
     *
     * @throws com.stellarloft.common.api.BizException 备注 10001；非 PENDING 20005
     */
    void rejectReview(Long answerId, String note);

    /**
     * 申诉通过后恢复发布：仅允许 {@code REJECTED -> PUBLISHED}；锁序与 {@link #approveReview(Long)} 一致
     * （先锁问题+板块、再 FOR UPDATE 锁回答行），计数口径一致但<b>不</b>重复发 QUESTION_ANSWERED 声望
     * （避免审核通过 + 申诉通过两次加分）。
     *
     * <p>幂等：已是 PUBLISHED 时返回 {@link com.stellarloft.content.vo.AppealRestoreOutcome#ALREADY_RESTORED}，
     * 不报错、不重复计数。DRAFT / PENDING / HIDDEN 等其他状态抛 {@code STATE_NOT_ALLOWED}（20005）。
     *
     * @throws com.stellarloft.common.api.BizException 回答不存在(20004)；非 REJECTED 且非 PUBLISHED(20005)
     */
    AppealRestoreOutcome approveRejectedFromAppeal(Long answerId);
}
