package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.content.dto.CommentCreateRequest;
import com.stellarloft.content.converter.CommentConverter;
import com.stellarloft.content.vo.CommentRef;
import com.stellarloft.content.vo.CommentView;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.entity.Comment;
import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.map.CommentMapper;
import com.stellarloft.content.map.ContentVisibility;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.CommentService;
import com.stellarloft.content.entity.CommentVote;
import com.stellarloft.content.map.CommentVoteMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.api.QuotaType;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.common.util.TextSnippets;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.content.client.UserFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 评论服务实现。
 *
 * <p>关键约束：
 * <ul>
 *   <li>帖子必须 PUBLISHED：草稿与已删帖一律 20004，互动域不接触非公开内容</li>
 *   <li>回复的 rootId 统一归并到顶级评论，因此展示层永远只有两级</li>
 *   <li>回复与作者信息全部批量查询（root_id IN / findBriefs），禁止逐条查库</li>
 *   <li>删除顶级评论级联删除回复，计数 delta 用删除前查出的回复数</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommentServiceImpl implements CommentService {

    /** 内容长度上限（与 t_comment.content VARCHAR(1000) 对齐，按码点计） */
    public static final int MAX_CONTENT_LENGTH = 1000;

    /** 每条顶级评论预览的回复条数 */
    public static final int REPLY_PREVIEW_LIMIT = 3;

    public static final String VOTE_UP = "UP";
    public static final String VOTE_DOWN = "DOWN";
    public static final String VOTE_NONE = "NONE";

    private final CommentMapper commentMapper;
    private final PostService postService;
    private final UserFacade userService;
    private final CommentRateLimiter commentRateLimiter;
    private final ApplicationEventPublisher eventPublisher;
    private final SensitiveContentGuard sensitiveWordChecker;
    /** @提醒轮次：评论正文是纯文本，按纯文本规则解析 */
    private final MentionService mentionService;
    /** 第二十三轮：列表装配 myVote 用（Mapper 注入合规，仅禁注入 CommentServiceImpl） */
    private final CommentVoteMapper commentVoteMapper;
    private final TransactionTemplate transactionTemplate;
    private final ContentQuotaService contentQuotaService;
    private final ContentCascadeDeleteService cascadeDeleteService;
    /** 拉黑扩域（P0）：评论 / 回复创建前的双向拦截，fail-closed */
    private final ContentBlockGuard contentBlockGuard;

    @Override
    public CommentView create(Long postId, Long authorId, CommentCreateRequest request) {
        // 治理域：锁定拦截在 Service 层（前端禁用只是体验，不能当防线）
        PostRef post = postService.requireCommentableRef(postId);
        UserBrief actor = userService.requireActiveUser(authorId);
        userService.assertCanCreateContent(authorId);
        // 拉黑守卫：事务外 + 配额前。回复要同时校验帖子作者与被回复评论作者，
        // 父评论在事务外预读一次（parentId / author_id 在本系统不可变，事务内仍会复读做二次防御）
        Comment parentPreview = request.parentId() == null ? null : requireComment(request.parentId());
        if (parentPreview != null && !parentPreview.getPostId().equals(postId)) {
            // 跨帖回复：按「评论不存在」处理，不泄漏其他帖子的评论
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        contentBlockGuard.assertNotBlocked(authorId, post.authorId(),
                parentPreview == null ? null : parentPreview.getAuthorId());
        // 每日创作配额（按提交次数计）
        var level = userService.levelOf(authorId);
        String content = normalizeContent(request.content());
        sensitiveWordChecker.assertClean(content);
        contentQuotaService.checkAvailable(authorId, level, QuotaType.COMMENT);
        commentRateLimiter.tryAcquire(authorId);

        record CreatedComment(Comment saved, Long parentAuthorId) {
        }

        CreatedComment created = transactionTemplate.execute(status -> {
            contentQuotaService.reserve(authorId, level, QuotaType.COMMENT);
            Comment parent = null;
            if (request.parentId() != null) {
                parent = requireComment(request.parentId());
                if (!parent.getPostId().equals(postId)) {
                    // 跨帖回复：按「评论不存在」处理，不泄漏其他帖子的评论
                    throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
                }
            }

            Comment comment = new Comment();
            comment.setPostId(postId);
            comment.setAuthorId(authorId);
            comment.setContent(content);
            if (parent != null) {
                // 回复的回复：root 仍取父评论所属的顶级评论，展示层不会出现第三层
                comment.setRootId(parent.getRootId() == null ? parent.getId() : parent.getRootId());
                comment.setParentId(parent.getId());
                comment.setReplyToUserId(parent.getAuthorId());
            }
            commentMapper.insert(comment);
            // 计数与热度同事务调整
            postService.adjustCommentCount(postId, 1);

            // 通知素材：接收者在事务内确定（顶级 → 帖子作者；回复 → 被回复者）
            Long recipientId = parent == null ? post.authorId() : parent.getAuthorId();
            eventPublisher.publishEvent(new CommentCreatedEvent(post.id(), post.title(), recipientId,
                    authorId, comment.getId(), parent != null));

            log.info("评论创建: commentId={}, postId={}, authorId={}, reply={}",
                    comment.getId(), postId, authorId, parent != null);
            return new CreatedComment(requireComment(comment.getId()),
                    parent == null ? null : parent.getAuthorId());
        });

        // @提醒查人在事务提交后执行，避免占着 DB 连接等 Feign
        Long recipientId = created.parentAuthorId() == null ? post.authorId() : created.parentAuthorId();
        mentionService.onCommentCreated(post.id(), created.saved().getId(), authorId,
                post.title(), content, recipientId);

        // 需要昵称的两个用户：评论者自己（已有摘要）+ 被回复者（回复时再批量查一次）
        Map<Long, UserBrief> briefs = new LinkedHashMap<>();
        briefs.put(actor.id(), actor);
        if (created.parentAuthorId() != null) {
            briefs.putAll(userService.findBriefs(List.of(created.parentAuthorId())));
        }
        return toView(created.saved(), briefs, List.of(), 0, Map.of());
    }

    @Override
    public PageResult<CommentView> pageRootComments(Long postId, int page, int pageSize,
                                                    String sort, Long viewerId) {
        // 已删除/草稿帖子的评论列表同样 404（潜规则：帖子不可见则评论不可见）
        postService.requirePublishedRef(postId);
        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);

        // 得分列是计算表达式 (upvote_count - downvote_count)，QueryWrapper 字符串列原样拼接不转义，括号写全
        QueryWrapper<Comment> wrapper = new QueryWrapper<>();
        wrapper.eq("post_id", postId).isNull("root_id");
        ContentVisibility.applyCommentAuthorVisible(wrapper, viewerId);
        if (!blockedIds.isEmpty()) {
            wrapper.notIn("author_id", blockedIds);
        }
        if ("score".equalsIgnoreCase(sort)) {
            wrapper.orderByDesc("(upvote_count - downvote_count)")
                    .orderByAsc("created_at")
                    .orderByAsc("id");
        } else if ("newest".equalsIgnoreCase(sort)) {
            wrapper.orderByDesc("created_at").orderByDesc("id");
        } else {
            wrapper.orderByAsc("created_at").orderByAsc("id");
        }
        Page<Comment> result = commentMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<CommentView> views = assemble(result.getRecords(), true, viewerId, blockedIds);
        return new PageResult<>(views, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<CommentView> pageReplies(Long rootId, int page, int pageSize, Long viewerId) {
        Comment root = requireComment(rootId);
        if (root.getRootId() != null) {
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        postService.requirePublishedRef(root.getPostId());
        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);
        if (root.getAuthorId() != null && blockedIds.contains(root.getAuthorId())) {
            // 父评论已因互黑隐藏：不再返回其回复，避免泄漏孤儿回复
            return new PageResult<>(List.of(), 0, page, pageSize);
        }

        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Comment::getRootId, rootId);
        ContentVisibility.applyCommentAuthorVisible(wrapper, viewerId);
        if (!blockedIds.isEmpty()) {
            wrapper.notIn(Comment::getAuthorId, blockedIds);
        }
        wrapper.orderByAsc(Comment::getCreatedAt).orderByAsc(Comment::getId);
        Page<Comment> result = commentMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<CommentView> views = assemble(result.getRecords(), false, viewerId, blockedIds);
        return new PageResult<>(views, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public void delete(Long commentId, Long operatorId) {
        requireComment(commentId);
        userService.requireActiveUser(operatorId);

        transactionTemplate.executeWithoutResult(status -> {
            Comment comment = requireCommentForUpdate(commentId);
            if (!comment.getAuthorId().equals(operatorId)) {
                // 非评论作者：只有帖子作者可以删。帖子已删/转草稿时无法判定 → 20004
                PostRef post = postService.requirePublishedRef(comment.getPostId());
                if (!post.authorId().equals(operatorId)) {
                    throw new BizException(ErrorCode.FORBIDDEN, "无权限删除该评论");
                }
            }

            int deleted = cascadeDeleteService.deletePostComment(commentId);
            int delta = -deleted;
            postService.adjustCommentCount(comment.getPostId(), delta);
            log.info("评论删除: commentId={}, operatorId={}, delta={}", commentId, operatorId, delta);
        });
    }

    // ===== 治理域轮次新增 =====

    @Override
    public CommentRef reportRef(Long commentId) {
        Comment comment = requireComment(commentId);
        // 帖子已隐藏/删除/转草稿时，其评论同样不可举报（不泄漏非公开内容的存在性）
        postService.requirePublishedRef(comment.getPostId());
        return toRef(comment);
    }

    @Override
    public CommentRef voteRef(Long commentId) {
        // 与 reportRef 同口径：评论未删 + 帖子公开；锁定不拦投票
        Comment comment = requireComment(commentId);
        postService.requirePublishedRef(comment.getPostId());
        return toRef(comment);
    }

    @Override
    public CommentRef adminRef(Long commentId) {
        return toRef(requireComment(commentId));
    }

    @Override
    @Transactional
    public void moderateDelete(Long commentId) {
        Comment comment = requireCommentForUpdate(commentId);
        // 跳过作者与帖子作者校验，但级联与计数口径与作者删除完全一致
        int deleted = cascadeDeleteService.deletePostComment(commentId);
        int delta = -deleted;
        postService.adjustCommentCount(comment.getPostId(), delta);
        log.info("评论管理员删除: commentId={}, postId={}, delta={}", commentId, comment.getPostId(), delta);
    }

    private static CommentRef toRef(Comment comment) {
        return CommentConverter.toRef(comment);
    }

    // ===== 内部辅助 =====

    /** 取未删除的评论；不存在/已删除 → 20004 */
    private Comment requireComment(Long commentId) {
        return Optional.ofNullable(commentMapper.selectById(commentId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
    }

    /**
     * 删除路径锁定读。回复必须先锁顶级评论，再锁自身，避免「删根评论」与「删回复」
     * 交叉持有行锁；同一评论重复删除在拿到锁后自然变成 404，不再重复扣计数。
     */
    private Comment requireCommentForUpdate(Long commentId) {
        Comment pre = requireComment(commentId);
        if (pre.getRootId() == null) {
            return Optional.ofNullable(commentMapper.selectByIdForUpdate(commentId))
                    .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
        }
        Optional.ofNullable(commentMapper.selectByIdForUpdate(pre.getRootId()))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
        return Optional.ofNullable(commentMapper.selectByIdForUpdate(commentId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
    }

    /** 内容归一化：trim 后按码点校验 1-1000（与 MySQL VARCHAR(1000) 的字符口径一致） */
    private String normalizeContent(String raw) {
        String content = raw == null ? "" : raw.trim();
        if (content.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "评论内容不能为空");
        }
        if (content.codePointCount(0, content.length()) > MAX_CONTENT_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "评论内容最多 1000 个字符");
        }
        return content;
    }

    /**
     * 批量组装评论视图。
     *
     * @param roots       顶级评论（withReplies=true）或回复（withReplies=false）
     * @param withReplies true 时额外查一次 root_id IN (...) 取全部回复，在内存分组并截取前 3 条
     * @param viewerId    登录查看者 ID（可空）；非空时一次批量 IN 查 myVote，禁 N+1
     */
    private List<CommentView> assemble(List<Comment> roots, boolean withReplies, Long viewerId,
                                       List<Long> blockedIds) {
        if (roots.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Comment>> repliesByRoot = withReplies
                ? loadReplies(roots.stream().map(Comment::getId).toList(), viewerId, blockedIds)
                : Map.of();

        // 一次批量取昵称：评论作者 + 被回复者（replyToUser 只展示昵称）
        Set<Long> userIds = new LinkedHashSet<>();
        List<Long> commentIds = new ArrayList<>();
        roots.forEach(comment -> userIds.add(comment.getAuthorId()));
        roots.forEach(comment -> commentIds.add(comment.getId()));
        repliesByRoot.values().forEach(replies -> replies.forEach(reply -> {
            userIds.add(reply.getAuthorId());
            if (reply.getReplyToUserId() != null) {
                userIds.add(reply.getReplyToUserId());
            }
        }));
        roots.forEach(root -> repliesByRoot.getOrDefault(root.getId(), List.of()).stream()
                .limit(REPLY_PREVIEW_LIMIT)
                .forEach(reply -> commentIds.add(reply.getId())));
        Map<Long, UserBrief> briefs = userService.findBriefs(userIds);
        Map<Long, Integer> myVotes = loadMyVotes(commentIds, viewerId);

        return roots.stream()
                .map(root -> {
                    List<Comment> all = repliesByRoot.getOrDefault(root.getId(), List.of());
                    List<CommentView> previews = all.stream()
                            .limit(REPLY_PREVIEW_LIMIT)
                            .map(reply -> toView(reply, briefs, List.of(), 0, myVotes))
                            .toList();
                    return toView(root, briefs, previews, all.size(), myVotes);
                })
                .toList();
    }

    /** 一次批量查询查看者在当前页所有评论（顶级 + 预览回复 / 回复页）的投票状态；游客或空列表直接返回空 map */
    private Map<Long, Integer> loadMyVotes(List<Long> commentIds, Long viewerId) {
        if (viewerId == null || commentIds.isEmpty()) {
            return Map.of();
        }
        List<CommentVote> votes = commentVoteMapper.selectList(
                new LambdaQueryWrapper<CommentVote>()
                        .in(CommentVote::getCommentId, commentIds)
                        .eq(CommentVote::getUserId, viewerId));
        Map<Long, Integer> result = new HashMap<>(votes.size());
        for (CommentVote vote : votes) {
            result.put(vote.getCommentId(), vote.getValue());
        }
        return result;
    }

    private static String myVoteOf(Map<Long, Integer> myVotes, Long commentId) {
        Integer value = myVotes.get(commentId);
        if (value == null) {
            return VOTE_NONE;
        }
        if (value == 1) {
            return VOTE_UP;
        }
        if (value == -1) {
            return VOTE_DOWN;
        }
        return VOTE_NONE;
    }

    /** 一次查询取回给定顶级评论下的全部回复（按时间升序），按 rootId 分组；作者封禁的回复与列表同口径过滤 */
    private Map<Long, List<Comment>> loadReplies(Collection<Long> rootIds, Long viewerId,
                                                 List<Long> blockedIds) {
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<Comment>()
                .in(Comment::getRootId, rootIds);
        ContentVisibility.applyCommentAuthorVisible(wrapper, viewerId);
        if (blockedIds != null && !blockedIds.isEmpty()) {
            // 预览前 3 条与 replyCount 都基于这份结果，必须同口径排除互黑作者
            wrapper.notIn(Comment::getAuthorId, blockedIds);
        }
        List<Comment> replies = commentMapper.selectList(wrapper
                .orderByAsc(Comment::getCreatedAt)
                .orderByAsc(Comment::getId));
        return replies.stream().collect(Collectors.groupingBy(Comment::getRootId,
                LinkedHashMap::new, Collectors.toList()));
    }

    private CommentView toView(Comment comment, Map<Long, UserBrief> briefs, List<CommentView> replies) {
        return toView(comment, briefs, replies, 0, Map.of());
    }

    private CommentView toView(Comment comment, Map<Long, UserBrief> briefs, List<CommentView> replies,
                               int replyCount, Map<Long, Integer> myVotes) {
        int upvoteCount = comment.getUpvoteCount() == null ? 0 : comment.getUpvoteCount();
        int downvoteCount = comment.getDownvoteCount() == null ? 0 : comment.getDownvoteCount();
        return new CommentView(
                comment.getId(),
                comment.getContent(),
                toAuthor(briefs, comment.getAuthorId()),
                comment.getCreatedAt(),
                toReplyToUser(briefs, comment.getReplyToUserId()),
                replyCount,
                replies,
                upvoteCount,
                downvoteCount,
                upvoteCount - downvoteCount,
                myVoteOf(myVotes, comment.getId()));
    }

    private PostAuthorResponse toAuthor(Map<Long, UserBrief> briefs, Long userId) {
        UserBrief brief = briefs.get(userId);
        return brief == null
                ? new PostAuthorResponse(userId, null, null, null, null)
                : new PostAuthorResponse(brief.id(), brief.username(), brief.nickname(), brief.avatarUrl(), brief.role());
    }

    private CommentView.ReplyToUser toReplyToUser(Map<Long, UserBrief> briefs, Long userId) {
        if (userId == null) {
            return null;
        }
        UserBrief brief = briefs.get(userId);
        return new CommentView.ReplyToUser(userId, brief == null ? null : brief.nickname());
    }
}
