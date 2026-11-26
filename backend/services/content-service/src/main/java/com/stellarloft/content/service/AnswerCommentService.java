package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.AnswerCommentCreateRequest;
import com.stellarloft.content.vo.AnswerCommentRef;
import com.stellarloft.content.vo.AnswerCommentView;

/**
 * 回答评论服务（第十八轮）：两级评论 + 分页 + 删除 + 治理引用。
 *
 * <p>可见性口径与帖子评论一致但主体换成「回答 + 所属问题」：
 * <ul>
 *   <li>创建：回答 PUBLISHED（否则 20004）+ 问题 PUBLISHED（否则 20004）且未锁定（否则 20005）</li>
 *   <li>列表：回答 PUBLISHED + 问题 PUBLISHED；锁定不拦阅读</li>
 *   <li>删除：评论作者本人，或该回答作者；管理员另有入口</li>
 * </ul>
 *
 * <p>错误顺序（与帖子评论逐字对齐）：可见性 → 账号状态 → 配额 → 内容 → 敏感词 → 频控 → 父评论。
 */
public interface AnswerCommentService {

    /** 发表顶级评论或回复；reply 时 parentId 必须属于同一回答 */
    AnswerCommentView create(Long answerId, Long authorId, AnswerCommentCreateRequest request);

    /** 顶级评论分页（游客可读，登录态装配 myVote）；每条带 replyCount 与前 3 条回复；sort=oldest|newest|score */
    PageResult<AnswerCommentView> pageRootComments(Long answerId, int page, int pageSize, String sort, Long viewerId);

    /** 展开某条顶级评论的回复（游客可读，登录态装配 myVote）；传入回复 ID → 20004 */
    PageResult<AnswerCommentView> pageReplies(Long rootId, int page, int pageSize, Long viewerId);

    /** 删除评论：评论作者或回答作者；顶级评论级联删除回复并按 1+回复数 扣减计数 */
    void delete(Long commentId, Long operatorId);

    /** 回答评论投票可见性入口：评论存在且未删 + 回答 PUBLISHED + 问题 PUBLISHED（否则 404/20004）；只读 */
    AnswerCommentRef voteRef(Long commentId);

    // ===== 治理域入口（只读快照 + 管理员删除） =====

    /** 举报快照：回答与问题都必须公开，否则 20004；questionId 作为举报的 context_id */
    AnswerCommentRef reportRef(Long commentId);

    /** 后台治理引用：只要求评论未删除；回答已删时 questionId = null（孤儿评论仍可处置） */
    AnswerCommentRef adminRef(Long commentId);

    /** 管理员删除：跳过作者 / 回答作者校验，级联与计数口径与 delete 完全一致 */
    void moderateDelete(Long commentId);
}