package com.stellarloft.content.service;

import com.stellarloft.content.dto.CommentCreateRequest;
import com.stellarloft.content.vo.CommentRef;
import com.stellarloft.content.vo.CommentView;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.api.BizException;

/**
 * 评论服务：两级评论（顶级 + 回复）、级联删除、按帖子分页。
 *
 * <p>计数一致性：插入/删除评论与 post.comment_count（含 hot_score）调整在同一事务内。
 */
public interface CommentService {

    /**
     * 发表评论或回复。
     *
     * @param postId   帖子 ID（必须已发布）
     * @param authorId 评论者
     * @param request  content 必填；parentId 非空表示回复
     * @throws com.stellarloft.common.api.BizException 帖子不存在/草稿(20004)；内容不合法(10001)；
     *                                                  父评论不存在或跨帖(20004)；评论过快(30002)
     */
    CommentView create(Long postId, Long authorId, CommentCreateRequest request);

    /**
     * 帖子下的一级评论分页（默认 oldest；每条带 replyCount 与前 3 条回复）。
     *
     * @param sort     oldest（默认）/ newest / score（得分降序 + 时间升序，第二十三轮新增，加法参数）
     * @param viewerId 登录查看者 ID（可空）；非空时批量回填 myVote，游客恒 NONE
     */
    PageResult<CommentView> pageRootComments(Long postId, int page, int pageSize, String sort, Long viewerId);

    /** 某条顶级评论下的回复分页（created_at 升序，可「加载更多」追加） */
    PageResult<CommentView> pageReplies(Long rootId, int page, int pageSize, Long viewerId);

    /**
     * 删除评论：评论作者本人，或该帖作者。
     * 顶级评论级联删除其下全部回复，计数按「1 + 回复数」扣减。
     */
    void delete(Long commentId, Long operatorId);

    // ===== 以下为治理域轮次新增（只增不改） =====

    /**
     * 举报目标摘要：评论未删除且<b>帖子仍公开</b>（帖子被隐藏/删除/转草稿 → 20004）。
     * summary 为评论前 80 字，postId 作为举报的 context_id。
     */
    CommentRef reportRef(Long commentId);

    /** 帖子评论投票可见性入口：评论存在且未删 + 帖子公开（草稿 / 待审 / 未通过 / 隐藏 / 已删 → 20004）；只读 */
    CommentRef voteRef(Long commentId);

    /** 后台治理引用：只要求评论未删除（帖子已隐藏时管理员仍可处置其评论） */
    CommentRef adminRef(Long commentId);

    /**
     * 管理员删除（跳过作者与帖子作者校验）：沿用「1 + 回复数」的级联与计数口径。
     * 重复删除 → 20004。
     */
    void moderateDelete(Long commentId);
}
