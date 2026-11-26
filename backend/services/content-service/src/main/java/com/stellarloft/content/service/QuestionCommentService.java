package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.QuestionCommentCreateRequest;
import com.stellarloft.content.vo.QuestionCommentRef;
import com.stellarloft.content.vo.QuestionCommentView;

/**
 * 问题评论服务（第二十一轮）：两级评论 + 分页 + 删除 + 治理引用。
 *
 * <p>可见性只有一层宿主（问题本身），比回答评论更简单：
 * <ul>
 *   <li>创建：问题 PUBLISHED（否则 20004）且未锁定（否则 20005）</li>
 *   <li>列表：问题 PUBLISHED；锁定不拦阅读</li>
 *   <li>删除：评论作者本人，或提问者；管理员另有入口</li>
 * </ul>
 *
 * <p>错误顺序（与回答评论逐字对齐）：可见性 → 账号状态 → 配额 → 内容 → 敏感词 → 频控 → 父评论。
 */
public interface QuestionCommentService {

    /** 发表顶级评论或回复；reply 时 parentId 必须属于同一问题 */
    QuestionCommentView create(Long questionId, Long authorId, QuestionCommentCreateRequest request);

    /**
     * 顶级评论分页（游客可读）；每条带 replyCount 与前 3 条回复。
     *
     * @param sort     oldest（默认）/ newest / score（得分降序 + 时间升序，第二十三轮新增，加法参数）
     * @param viewerId 登录查看者 ID（可空）；非空时批量回填 myVote，游客恒 NONE
     */
    PageResult<QuestionCommentView> pageRootComments(Long questionId, int page, int pageSize, String sort, Long viewerId);

    /** 展开某条顶级评论的回复（游客可读，保持时间序）；传入回复 ID → 20004 */
    PageResult<QuestionCommentView> pageReplies(Long rootId, int page, int pageSize, Long viewerId);

    /** 删除评论：评论作者或提问者；顶级评论级联删除回复并按 1+回复数 扣减计数 */
    void delete(Long commentId, Long operatorId);

    // ===== 治理域入口（只读快照 + 管理员删除） =====

    /** 举报快照：问题必须公开，否则 20004；问题 ID 作为举报的 context_id */
    QuestionCommentRef reportRef(Long commentId);

    /** 问题评论投票可见性入口：评论存在且未删 + 问题 PUBLISHED（否则 20004）；只读。锁定不拦投票 */
    QuestionCommentRef voteRef(Long commentId);

    /** 后台治理引用：只要求评论未删除；questionId 取评论行自带宿主 ID，恒非空（孤儿评论仍可处置） */
    QuestionCommentRef adminRef(Long commentId);

    /** 管理员删除：跳过作者 / 提问者校验，级联与计数口径与 delete 完全一致 */
    void moderateDelete(Long commentId);
}