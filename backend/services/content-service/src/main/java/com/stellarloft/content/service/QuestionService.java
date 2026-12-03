package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.AppealRestoreOutcome;
import com.stellarloft.content.vo.QuestionAdminRef;
import com.stellarloft.content.dto.QuestionCreateRequest;
import com.stellarloft.content.vo.QuestionDetailResponse;
import com.stellarloft.content.vo.QuestionListItemResponse;
import com.stellarloft.content.dto.query.QuestionListQuery;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.vo.QuestionReviewItem;
import com.stellarloft.content.dto.QuestionUpdateRequest;
import com.stellarloft.common.api.BizException;

/**
 * 问题服务：写路径（提问 / 编辑 / 删除）与读路径（列表 / 详情）。
 *
 * <p>关键约束：
 * <ul>
 *   <li>公开查询必须显式带 status='PUBLISHED'（草稿概念不存在，但 HIDDEN 为治理轮预留）</li>
 *   <li>计数（用户提问数 / 板块与标签问题数 / 问题回答数与热度）与数据变更同一事务，全部原子 SQL</li>
 *   <li>删除问题级联删除回答，并按作者分组扣减各回答者的 answer_count</li>
 *   <li>列表批量组装作者 / 板块 / 标签（禁止 N+1），且排除正文大字段</li>
 * </ul>
 */
public interface QuestionService {

    /**
     * 提问（提问即发布，无草稿）；审核策略命中时落 PENDING（计数与通知延迟到通过时）。
     *
     * @throws com.stellarloft.common.api.BizException 板块不存在(20004)/停用(20005)；校验失败(10001)；账号非 ACTIVE(10005)
     */
    QuestionDetailResponse create(Long authorId, QuestionCreateRequest request);

    /**
     * 编辑问题（仅作者；标签全量覆盖）：PENDING → 20005；REJECTED → 重新判定；
     * PUBLISHED 保持并做板块/标签计数差集（REJECTED 从未计数，转 PUBLISHED 只加不减）。
     *
     * @throws com.stellarloft.common.api.BizException 问题不存在(20004)；非作者(10004)；校验失败(10001)
     */
    QuestionDetailResponse update(Long questionId, Long operatorId, QuestionUpdateRequest request);

    /**
     * 删除问题（仅作者）：逻辑删除问题并级联逻辑删除其全部回答，
     * 按回答作者分组扣减 answer_count，同步板块 / 标签 / 提问者计数与热度。
     */
    void delete(Long questionId, Long operatorId);

    /**
     * 公开问题列表（游客可访问）；following=true 时必须已登录（viewerId 非空）。
     * {@code followingTags=true}（V52）只看我关注标签的问题，同样必须已登录，且与 {@code following} 互斥。
     */
    PageResult<QuestionListItemResponse> pagePublished(QuestionListQuery query);

    /** 我的问题（需登录），按创建时间倒序；等价于 pageMine(authorId, "ALL", page, pageSize) */
    PageResult<QuestionListItemResponse> pageMine(Long authorId, int page, int pageSize);

    /**
     * 我的问题（需登录）：status=ALL|PUBLISHED|PENDING|REJECTED（默认 ALL），
     * 按创建时间倒序；HIDDEN 对作者同样不可见（治理域口径）。
     */
    PageResult<QuestionListItemResponse> pageMine(Long authorId, String status, int page, int pageSize);

    /**
     * 问题详情（游客可访问）：HIDDEN / 已删除一律 404；
     * PENDING / REJECTED 仅提问者可见（带 reviewNote，不记浏览）；
     * 浏览按「问题 + 查看者 + 自然日」去重后 +1。
     *
     * @param viewerId 当前登录用户 ID（游客为 null）
     * @param clientIp 客户端 IP（游客去重用的 key 来源）
     */
    QuestionDetailResponse getDetail(Long questionId, Long viewerId, String clientIp);

    /**
     * 取已发布问题摘要（id / 提问者 / 标题），供回答与通知模块使用。
     * 不存在、已删除、HIDDEN 一律抛 20004「问题不存在」，不泄漏非公开内容的存在性。
     */
    QuestionRef requirePublishedRef(Long questionId);

    /** 带查看者的公开问题引用；提问者可越过作者停用限制。 */
    QuestionRef requirePublishedRef(Long questionId, Long viewerId);

    // ===== 以下为治理域轮次新增（只增不改） =====

    /** 举报目标摘要：仅 PUBLISHED（隐藏 / 已删一律 20004） */
    QuestionRef reportRef(Long questionId);

    /**
     * 回答创建前的校验：PUBLISHED 且未锁定。
     *
     * @throws com.stellarloft.common.api.BizException 不可见 20004；已锁定 20005「问题已锁定」
     */
    QuestionRef requireAnswerableRef(Long questionId);

    // ===== 以下为第二十一轮新增（只增不改） =====

    /** 问题评论计数原子调整；问题已删除时静默返回 0（不抛错） */
    void adjustCommentCount(Long questionId, int delta);

    /** 后台治理引用：允许读到 HIDDEN，带出状态与三个标志位（不存在 / 已删 20004） */
    QuestionAdminRef adminRef(Long questionId);

    /**
     * 后台问题分页：status=ALL|PUBLISHED|HIDDEN（默认 ALL），keyword 匹配标题与正文，
     * 按创建时间倒序；复用列表组装，不含正文大字段。
     */
    PageResult<QuestionListItemResponse> adminPage(String status, String keyword, int page, int pageSize);

    /** 置顶 / 取消置顶（影响列表排序首位） */
    void setPinned(Long questionId, boolean pinned);

    /** 加精 / 取消加精 */
    void setFeatured(Long questionId, boolean featured);

    /** 隐藏 / 恢复：只允许 PUBLISHED ↔ HIDDEN，其余 20005；<b>不改任何计数</b> */
    void setHidden(Long questionId, boolean hidden);

    /** 锁定 / 解锁：锁定后禁止新回答，已有回答保留 */
    void setLocked(Long questionId, boolean locked);

    /**
     * 管理员删除（跳过作者校验）：级联删除回答，<b>用户侧只按 PUBLISHED/HIDDEN 回答扣减</b>，
     * 问题侧只扣可见回答数以保持热度不变式；问题自身的板块 / 标签 / 提问者计数
     * 仅在问题曾公开（PUBLISHED/HIDDEN）时扣减，待审/未通过的删除不动计数。
     */
    void moderateDelete(Long questionId);

    // ===== 以下为审核运营轮次新增（只增不改） =====

    /** 待审问题队列：仅 PENDING，按提交时间升序；组装板块名与作者（含角色） */
    PageResult<QuestionReviewItem> reviewPage(int page, int pageSize);

    /** 待审问题数量 */
    int countPendingReview();

    /**
     * 审核通过：仅 PENDING；转 PUBLISHED + reviewed_at + 清 review_note，
     * 提问者 / 板块 / 标签计数各 +1（问题没有 published_at，不造该字段）。
     * 非 PENDING → 20005。
     */
    void approveReview(Long questionId);

    /**
     * 审核驳回：仅 PENDING；转 REJECTED + review_note（必填 1-255）+ reviewed_at，不动计数。
     *
     * @throws com.stellarloft.common.api.BizException 备注 10001；非 PENDING 20005
     */
    void rejectReview(Long questionId, String note);

    /**
     * 申诉通过后恢复发布：仅允许 {@code REJECTED -> PUBLISHED}；锁序/计数口径与 {@link #approveReview(Long)}
     * 一致（板块 requireActive -> FOR UPDATE 锁问题行 -> 校验 boardId 未漂移），不重复发声望。
     *
     * <p>幂等：已是 PUBLISHED 时返回 {@link com.stellarloft.content.vo.AppealRestoreOutcome#ALREADY_RESTORED}，
     * 不报错、不重复计数。DRAFT / PENDING / HIDDEN 等其他状态抛 {@code STATE_NOT_ALLOWED}（20005）。
     *
     * @throws com.stellarloft.common.api.BizException 问题不存在(20004)；非 REJECTED 且非 PUBLISHED(20005)
     */
    AppealRestoreOutcome approveRejectedFromAppeal(Long questionId);

    /**
     * 标签合并的 qa 侧步骤（审核运营轮次新增）：把 source 标签的问题关联行迁移到 target
     * （target 已有的跳过，删除 source 的全部关联行）。
     * 只动 t_question_tag 关联行，不动 t_tag 计数（由 content 的 TagService.merge 重算）；
     * 编排方是 moderation 的 TaxonomyAdminService，与其审计日志同一事务。
     *
     * @return 迁移的关联行数（诊断用）
     */
    int mergeTagRelations(Long sourceTagId, Long targetTagId);
}
