package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.AppealRestoreOutcome;
import com.stellarloft.content.vo.PostAdminRef;
import com.stellarloft.content.dto.PostCreateRequest;
import com.stellarloft.content.vo.PostDetailResponse;
import com.stellarloft.content.service.PostInteractionCounts;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.content.vo.PostReviewItem;
import com.stellarloft.content.dto.PostUpdateRequest;

import java.util.List;
import com.stellarloft.common.api.BizException;

/**
 * 帖子服务：写路径（创建/更新/发布/删除）与读路径（列表/搜索/详情）。
 * 计数维护（用户/板块/标签）与状态变更在同一事务内完成；
 * 列表查询批量组装作者/板块/标签（禁止 N+1）且排除正文大字段。
 */
public interface PostService {

    /**
     * 创建帖子（草稿或直接发布）。
     *
     * @throws com.stellarloft.common.api.BizException 板块不存在(20004)；发布校验失败(10001)
     */
    PostDetailResponse create(Long authorId, PostCreateRequest request);

    /**
     * 更新帖子（仅作者；标签全量覆盖）。
     * 已发布帖子保存时始终按发布校验（内容仍公开可见）；publish 仅用于草稿转发布。
     *
     * @throws com.stellarloft.common.api.BizException 帖子不存在(20004)；非作者(10004)；校验失败(10001)
     */
    PostDetailResponse update(Long postId, Long operatorId, PostUpdateRequest request);

    /**
     * 发布：接受 DRAFT 与 REJECTED（被驳回内容改后重提，走同一策略重新判定）；
     * 其余状态（PENDING / PUBLISHED / HIDDEN）抛 20005。命中策略 → PENDING（不计数）。
     */
    PostDetailResponse publish(Long postId, Long operatorId);

    /**
     * 逻辑删除帖子（仅作者）。
     * 原状态为 PUBLISHED 时同步扣减用户/板块/标签计数（同一事务）；草稿不影响任何计数。
     */
    void delete(Long postId, Long operatorId);

    // ===== 读路径 =====

    /**
     * 公开帖子列表（仅 PUBLISHED；游客可访问）。
     *
     * @param boardId  板块过滤（可空）
     * @param tagId    标签过滤（可空；标签不存在抛 20004）
     * @param authorId 作者过滤（可空）
     * @param keyword  关键词（可空；标题 + 正文 LIKE；通配符剥离）
     * @param sort     latest（默认）/ hot
     */
    PageResult<PostListItemResponse> pagePublished(int page, int pageSize, Long boardId, Long tagId,
                                                   Long authorId, String keyword, String sort);

    /**
     * 公开帖子列表（带关注流过滤，问答 / 关注轮次新增）。
     *
     * <p>following=true 时只返回 viewer 关注作者的帖子；此时 authorId 被忽略（关注流优先）。
     * 未登录（viewerId=null）而 following=true → 10003：查询参数无法被 Security 拦截，必须在 Service 强制校验。
     *
     * @param following 是否只看关注的人
     * @param viewerId  当前登录用户 ID（游客为 null）
     */
    PageResult<PostListItemResponse> pagePublished(int page, int pageSize, Long boardId, Long tagId,
                                                   Long authorId, String keyword, String sort,
                                                   boolean following, Long viewerId);

    /**
     * 公开帖子列表（带关注标签流，标签关注轮次 V52 新增）。
     *
     * <p>followingTags=true 时只返回「带有任一我关注的<b>启用</b>标签」的帖子；可与 boardId / tagId /
     * keyword / sort 组合，但<b>与 following=true 互斥</b>（同时传 → 10001）。未登录 → 10003。
     * 关注了 0 个启用标签 → 直接空页（不查库）。
     *
     * @param following     是否只看关注的人
     * @param followingTags 是否只看我关注标签的内容
     * @param viewerId      当前登录用户 ID（游客为 null）
     */
    PageResult<PostListItemResponse> pagePublished(int page, int pageSize, Long boardId, Long tagId,
                                                   Long authorId, String keyword, String sort,
                                                   boolean following, boolean followingTags, Long viewerId);

    /**
     * 我的帖子（需登录）：status=ALL|DRAFT|PENDING|REJECTED|PUBLISHED（默认 ALL），
     * 按 updated_at 降序；HIDDEN 对作者同样不可见（治理域口径）。
     */
    PageResult<PostListItemResponse> pageMine(Long operatorId, String status, int page, int pageSize);

    /**
     * 帖子详情（游客可访问）。
     * PUBLISHED：任何人可见，浏览按「帖 + 查看者 + 自然日」去重后 +1（作者本人也计一次）；
     * DRAFT / PENDING / REJECTED：仅作者可见（审核横幅）；其他（含 HIDDEN）一律 404。
     *
     * @param viewerId 当前登录用户 ID（游客为 null）
     * @param clientIp 客户端 IP（游客浏览去重用的 key 来源；已登录时忽略）
     */
    PostDetailResponse getDetail(Long postId, Long viewerId, String clientIp);

    // ===== 以下为互动域轮次新增（只增不改） =====

    /**
     * 取已发布帖子摘要（id / authorId / title），供评论、互动、通知等模块使用。
     *
     * <p>不存在、草稿（含作者本人）、已删除一律抛 20004「帖子不存在」：
     * 互动域不允许接触任何非公开内容，也不泄漏草稿的存在性。
     */
    PostRef requirePublishedRef(Long postId);

    /** 评论数调整（含回复，delta 可负；内部 GREATEST 兜底且同步 hot_score += 15*delta） */
    void adjustCommentCount(Long postId, int delta);

    /** 点赞数调整（delta 可负；同时 hot_score += 5*delta） */
    void adjustLikeCount(Long postId, int delta);

    /** 收藏数调整（delta 可负；同时 hot_score += 10*delta） */
    void adjustFavoriteCount(Long postId, int delta);

    /**
     * 读取帖子的点赞 / 收藏计数（互动按钮回显用）。
     *
     * @throws com.stellarloft.common.api.BizException 不存在、草稿、已删除 → 20004
     */
    PostInteractionCounts getInteractionCounts(Long postId);

    /**
     * 按 ID 顺序批量组装已发布帖子列表项（不存在的 ID 直接跳过）。
     * 供互动域的「我的收藏」使用：收藏关系在 interaction，帖子组装留在 content，互不越界。
     */
    List<PostListItemResponse> listItemsByIds(List<Long> postIds);

    // ===== 以下为治理域轮次新增（只增不改） =====

    /**
     * 举报目标摘要：仅 PUBLISHED（草稿 / 隐藏 / 已删一律 20004，不泄漏非公开内容的存在性）。
     */
    PostRef reportRef(Long postId);

    /**
     * 评论创建前的校验：PUBLISHED 且未锁定。
     *
     * @throws com.stellarloft.common.api.BizException 不可见 20004；已锁定 20005「帖子已锁定」
     */
    PostRef requireCommentableRef(Long postId);

    /**
     * 后台治理引用：允许读到 DRAFT / HIDDEN，带出状态与三个标志位。
     * 供 moderation 在处置前做「版主只能处置 USER 的内容」的角色校验。
     *
     * @throws com.stellarloft.common.api.BizException 不存在 / 已删除 20004
     */
    PostAdminRef adminRef(Long postId);

    /**
     * 后台帖子分页：status=ALL|PUBLISHED|DRAFT|HIDDEN（默认 ALL），keyword 匹配标题与正文，
     * 按创建时间倒序；复用列表组装（含作者 role / 板块 / 统计 / 标志），不含正文大字段。
     */
    PageResult<PostListItemResponse> adminPage(String status, String keyword, int page, int pageSize);

    /** 置顶 / 取消置顶：仅 PUBLISHED / HIDDEN 可操作，DRAFT → 20005 */
    void setPinned(Long postId, boolean pinned);

    /** 加精 / 取消加精：仅 PUBLISHED / HIDDEN 可操作 */
    void setFeatured(Long postId, boolean featured);

    /**
     * 隐藏 / 恢复：只允许 PUBLISHED ↔ HIDDEN，其余状态 20005。
     * <b>不改任何计数</b>（仅可见性）；隐藏后对所有非管理员 404（含作者）。
     */
    void setHidden(Long postId, boolean hidden);

    /** 锁定 / 解锁：仅 PUBLISHED / HIDDEN 可操作；锁定后禁止新评论，已有评论保留 */
    void setLocked(Long postId, boolean locked);

    /**
     * 管理员删除（跳过作者校验）：PUBLISHED / HIDDEN 都视为「曾公开」并扣减作者 / 板块 / 标签计数；
     * DRAFT / PENDING / REJECTED 从未计数，不扣。重复删除 → 20004。
     */
    void moderateDelete(Long postId);

    // ===== 以下为审核运营轮次新增（只增不改） =====

    /**
     * 待审帖子队列：仅 PENDING，按提交时间升序（先提交先审），不含正文大字段；
     * 组装板块名与作者（含角色，供版主角色校验展示）。
     */
    PageResult<PostReviewItem> reviewPage(int page, int pageSize);

    /** 待审帖子数量（审核队列角标用） */
    int countPendingReview();

    /**
     * 审核通过：仅 PENDING；转 PUBLISHED + published_at=now + reviewed_at + 清 review_note，
     * 用户 / 板块 / 标签计数各 +1（一次性；PENDING 期间从未计过）。非 PENDING → 20005（幂等防线）。
     */
    void approveReview(Long postId);

    /**
     * 审核驳回：仅 PENDING；转 REJECTED + review_note（必填 1-255）+ reviewed_at，不动任何计数。
     *
     * @throws com.stellarloft.common.api.BizException 备注 10001；非 PENDING 20005
     */
    void rejectReview(Long postId, String note);

    /**
     * 申诉通过后恢复发布：仅允许 {@code REJECTED -> PUBLISHED}；锁序/计数口径与 {@link #approveReview(Long)}
     * 一致（板块 requireActive -> FOR UPDATE 锁帖子行 -> 校验 boardId 未漂移），但不重复发声望。
     *
     * <p>幂等：已是 PUBLISHED 时返回 {@link com.stellarloft.content.vo.AppealRestoreOutcome#ALREADY_RESTORED}，
     * 不报错、不重复计数。DRAFT / PENDING / HIDDEN 等其他状态抛 {@code STATE_NOT_ALLOWED}（20005）。
     *
     * @throws com.stellarloft.common.api.BizException 帖子不存在(20004)；非 REJECTED 且非 PUBLISHED(20005)
     */
    AppealRestoreOutcome approveRejectedFromAppeal(Long postId);
}
