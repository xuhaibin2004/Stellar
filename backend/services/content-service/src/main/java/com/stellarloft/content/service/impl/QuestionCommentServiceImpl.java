package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.api.QuotaType;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.common.util.TextSnippets;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.dto.QuestionCommentCreateRequest;
import com.stellarloft.content.converter.QuestionCommentConverter;
import com.stellarloft.content.vo.QuestionCommentRef;
import com.stellarloft.content.vo.QuestionCommentView;
import com.stellarloft.content.entity.QuestionComment;
import com.stellarloft.content.event.QuestionCommentCreatedEvent;
import com.stellarloft.content.map.QuestionCommentMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.QuestionCommentService;
import com.stellarloft.content.entity.QuestionCommentVote;
import com.stellarloft.content.map.QuestionCommentVoteMapper;
import com.stellarloft.content.map.ContentVisibility;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.service.QuestionService;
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
 * 问题评论服务实现。
 *
 * <p>关键约束：
 * <ul>
 *   <li>可见性只有一层宿主：隐藏 / 待审 / 未通过 / 已删问题一律 20004</li>
 *   <li>锁定问题只拦新提交，不拦阅读（沿用「锁定只拦新提交」口径）</li>
 *   <li>回复的 rootId 统一归并到顶级评论，展示层永远只有两级</li>
 *   <li>回复与作者信息全部批量查询（root_id IN / findBriefs），禁止逐条查库</li>
 *   <li>删除顶级评论级联删除回复，计数 delta 用删除前查出的回复数（1 + replyCount）</li>
 *   <li>问题评论不进声望账本，也不动问题热度</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionCommentServiceImpl implements QuestionCommentService {

    /** 内容长度上限（与 t_question_comment.content VARCHAR(1000) 对齐，按码点计） */
    public static final int MAX_CONTENT_LENGTH = 1000;

    /** 每条顶级评论预览的回复条数 */
    public static final int REPLY_PREVIEW_LIMIT = 3;

    public static final String VOTE_UP = "UP";
    public static final String VOTE_DOWN = "DOWN";
    public static final String VOTE_NONE = "NONE";

    private final QuestionCommentMapper questionCommentMapper;
    private final QuestionService questionService;
    private final UserFacade userService;
    /** 只复用频控接口，不依赖评论实体（qa.comment 禁止 import comment.entity / mapper / service） */
    private final CommentRateLimiter commentRateLimiter;
    private final ApplicationEventPublisher eventPublisher;
    private final SensitiveContentGuard sensitiveWordChecker;
    /** 问题评论是纯文本，按纯文本规则解析 @ */
    private final MentionService mentionService;
    /** 第二十三轮：列表装配 myVote 用（Mapper 注入合规，仅禁注入 QuestionCommentServiceImpl） */
    private final QuestionCommentVoteMapper questionCommentVoteMapper;
    private final TransactionTemplate transactionTemplate;
    private final ContentQuotaService contentQuotaService;
    private final ContentCascadeDeleteService cascadeDeleteService;
    /** 拉黑扩域（P0）：问题评论 / 回复创建前的双向拦截，fail-closed */
    private final ContentBlockGuard contentBlockGuard;

    @Override
    public QuestionCommentView create(Long questionId, Long authorId, QuestionCommentCreateRequest request) {
        // 可见性与跨服务校验均放在本地事务外（PERF-01）
        QuestionRef question = questionService.requireAnswerableRef(questionId);
        UserBrief actor = userService.requireActiveUser(authorId);
        userService.assertCanCreateContent(authorId);
        // 拉黑守卫：事务外 + 配额前。回复要同时校验提问者与被回复评论作者
        QuestionComment parentPreview = request.parentId() == null ? null : requireComment(request.parentId());
        if (parentPreview != null && !parentPreview.getQuestionId().equals(questionId)) {
            // 跨问题回复：按「评论不存在」处理，不泄漏其他问题的评论
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        contentBlockGuard.assertNotBlocked(authorId, question.authorId(),
                parentPreview == null ? null : parentPreview.getAuthorId());
        // 每日创作配额（按提交次数计）
        var level = userService.levelOf(authorId);
        String content = normalizeContent(request.content());
        sensitiveWordChecker.assertClean(content);
        contentQuotaService.checkAvailable(authorId, level, QuotaType.COMMENT);
        commentRateLimiter.tryAcquire(authorId);

        record CreatedQuestionComment(QuestionComment saved, Long parentAuthorId) {
        }

        CreatedQuestionComment created = transactionTemplate.execute(status -> {
            contentQuotaService.reserve(authorId, level, QuotaType.COMMENT);
            QuestionComment parent = null;
            if (request.parentId() != null) {
                parent = requireComment(request.parentId());
                if (!parent.getQuestionId().equals(questionId)) {
                    // 跨问题回复：按「评论不存在」处理，不泄漏其他问题的评论
                    throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
                }
            }

            QuestionComment comment = new QuestionComment();
            comment.setQuestionId(questionId);
            comment.setAuthorId(authorId);
            comment.setContent(content);
            if (parent != null) {
                // 回复的回复：root 仍取父评论所属的顶级评论，展示层不会出现第三层
                comment.setRootId(parent.getRootId() == null ? parent.getId() : parent.getRootId());
                comment.setParentId(parent.getId());
                comment.setReplyToUserId(parent.getAuthorId());
            }
            questionCommentMapper.insert(comment);
            // 计数同事务调整
            questionService.adjustCommentCount(questionId, 1);

            // 通知素材：接收者在事务内确定（顶级 → 提问者；回复 → 被回复者）
            Long recipientId = parent == null ? question.authorId() : parent.getAuthorId();
            eventPublisher.publishEvent(new QuestionCommentCreatedEvent(questionId, question.title(),
                    recipientId, authorId, comment.getId(), parent != null));

            log.info("问题评论创建: commentId={}, questionId={}, authorId={}, reply={}",
                    comment.getId(), questionId, authorId, parent != null);
            return new CreatedQuestionComment(requireComment(comment.getId()),
                    parent == null ? null : parent.getAuthorId());
        });

        // @提醒查人在事务提交后执行，避免持库连接等待 Feign
        Long recipientId = created.parentAuthorId() == null ? question.authorId() : created.parentAuthorId();
        mentionService.onQuestionCommentCreated(questionId, created.saved().getId(), authorId,
                question.title(), content, recipientId);

        Map<Long, UserBrief> briefs = new LinkedHashMap<>();
        briefs.put(actor.id(), actor);
        if (created.parentAuthorId() != null) {
            briefs.putAll(userService.findBriefs(List.of(created.parentAuthorId())));
        }
        return toView(created.saved(), briefs, List.of(), 0, Map.of());
    }

    @Override
    public PageResult<QuestionCommentView> pageRootComments(Long questionId, int page, int pageSize,
                                                            String sort, Long viewerId) {
        // 问题不可见则评论不可见；锁定问题不拦阅读
        questionService.requirePublishedRef(questionId);
        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);

        // 得分列是计算表达式 (upvote_count - downvote_count)，QueryWrapper 字符串列原样拼接不转义，括号写全
        QueryWrapper<QuestionComment> wrapper = new QueryWrapper<>();
        wrapper.eq("question_id", questionId).isNull("root_id");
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
        Page<QuestionComment> result = questionCommentMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<QuestionCommentView> views = assemble(result.getRecords(), true, viewerId, blockedIds);
        return new PageResult<>(views, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<QuestionCommentView> pageReplies(Long rootId, int page, int pageSize, Long viewerId) {
        QuestionComment root = requireComment(rootId);
        if (root.getRootId() != null) {
            // 只能对顶级评论展开回复
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        questionService.requirePublishedRef(root.getQuestionId());
        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);
        if (root.getAuthorId() != null && blockedIds.contains(root.getAuthorId())) {
            // 父评论已因互黑隐藏：不再返回其回复，避免泄漏孤儿回复
            return new PageResult<>(List.of(), 0, page, pageSize);
        }

        LambdaQueryWrapper<QuestionComment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(QuestionComment::getRootId, rootId);
        ContentVisibility.applyCommentAuthorVisible(wrapper, viewerId);
        if (!blockedIds.isEmpty()) {
            wrapper.notIn(QuestionComment::getAuthorId, blockedIds);
        }
        wrapper.orderByAsc(QuestionComment::getCreatedAt).orderByAsc(QuestionComment::getId);
        Page<QuestionComment> result = questionCommentMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<QuestionCommentView> views = assemble(result.getRecords(), false, viewerId, blockedIds);
        return new PageResult<>(views, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public void delete(Long commentId, Long operatorId) {
        requireComment(commentId);
        // 禁言用户仍可删自己的评论：只用 requireActiveUser，不调 assertCanCreateContent
        userService.requireActiveUser(operatorId);

        transactionTemplate.executeWithoutResult(status -> {
            QuestionComment comment = requireCommentForUpdate(commentId);
            if (!comment.getAuthorId().equals(operatorId)) {
                // 非评论作者：只有提问者可以删。问题不可见时无法判定 → 20004
                QuestionRef question = questionService.requirePublishedRef(comment.getQuestionId());
                if (!question.authorId().equals(operatorId)) {
                    throw new BizException(ErrorCode.FORBIDDEN, "无权限删除该评论");
                }
            }

            int delta = cascadeDelete(comment);
            questionService.adjustCommentCount(comment.getQuestionId(), delta);
            log.info("问题评论删除: commentId={}, operatorId={}, delta={}", commentId, operatorId, delta);
        });
    }

    // ===== 治理域入口 =====

    @Override
    public QuestionCommentRef reportRef(Long commentId) {
        QuestionComment comment = requireComment(commentId);
        // 问题隐藏 / 待审 / 未通过 / 已删时，其评论同样不可举报
        questionService.requirePublishedRef(comment.getQuestionId());
        return toRef(comment);
    }

    @Override
    public QuestionCommentRef voteRef(Long commentId) {
        // 与 reportRef 同口径：评论未删 + 问题 PUBLISHED；锁定问题不拦投票
        QuestionComment comment = requireComment(commentId);
        questionService.requirePublishedRef(comment.getQuestionId());
        return toRef(comment);
    }

    @Override
    public QuestionCommentRef adminRef(Long commentId) {
        // 只要求评论未删除；questionId 取评论行自带宿主 ID，恒非空——
        // 问题已删时仍指向原 ID，治理删除照常可用（不存在回答评论的孤儿置空分支）
        QuestionComment comment = requireComment(commentId);
        return toRef(comment);
    }

    @Override
    @Transactional
    public void moderateDelete(Long commentId) {
        QuestionComment comment = requireCommentForUpdate(commentId);
        // 跳过作者与提问者校验，但级联与计数口径与作者删除完全一致
        int delta = cascadeDelete(comment);
        questionService.adjustCommentCount(comment.getQuestionId(), delta);
        log.info("问题评论管理员删除: commentId={}, questionId={}, delta={}",
                commentId, comment.getQuestionId(), delta);
    }

    // ===== 内部辅助 =====

    /**
     * 逻辑删除评论并返回计数 delta：顶级评论级联删除回复，delta = -(1 + replyCount)；回复 delta = -1。
     *
     * <p>必须先统计再删除：MyBatis-Plus 的逻辑删除会让后续 selectCount 自动带 deleted = 0。
     */
    private int cascadeDelete(QuestionComment comment) {
        return -cascadeDeleteService.deleteQuestionComment(comment.getId());
    }

    private static QuestionCommentRef toRef(QuestionComment comment) {
        return QuestionCommentConverter.toRef(comment);
    }

    /** 取未删除的评论；不存在/已删除 → 20004 */
    private QuestionComment requireComment(Long commentId) {
        return Optional.ofNullable(questionCommentMapper.selectById(commentId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
    }

    /**
     * 删除路径锁定读。回复必须先锁顶级评论，再锁自身，避免「删根评论」与「删回复」
     * 交叉持有行锁；同一评论重复删除在拿到锁后自然变成 404，不再重复扣计数。
     */
    private QuestionComment requireCommentForUpdate(Long commentId) {
        QuestionComment pre = requireComment(commentId);
        if (pre.getRootId() == null) {
            return Optional.ofNullable(questionCommentMapper.selectByIdForUpdate(commentId))
                    .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
        }
        Optional.ofNullable(questionCommentMapper.selectByIdForUpdate(pre.getRootId()))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
        return Optional.ofNullable(questionCommentMapper.selectByIdForUpdate(commentId))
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
     * @param rows        顶级评论（withReplies=true）或回复（withReplies=false）
     * @param withReplies true 时额外查一次 root_id IN (...) 取全部回复，在内存分组并截取前 3 条
     * @param viewerId    登录查看者 ID（可空）；非空时一次批量 IN 查 myVote，禁 N+1
     */
    private List<QuestionCommentView> assemble(List<QuestionComment> rows, boolean withReplies, Long viewerId,
                                               List<Long> blockedIds) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<QuestionComment>> repliesByRoot = withReplies
                ? loadReplies(rows.stream().map(QuestionComment::getId).toList(), viewerId, blockedIds)
                : Map.of();

        // 一次批量取昵称：评论作者 + 被回复者（replyToUser 只展示昵称）
        // 注意：168 走 withReplies=false，rows 本身就是回复，被回复者不在 repliesByRoot 里，
        // 必须在这里一并收集，否则 replyToUser.nickname 会是 null（前端显示「已注销用户」）
        Set<Long> userIds = new LinkedHashSet<>();
        List<Long> commentIds = new ArrayList<>();
        rows.forEach(comment -> {
            commentIds.add(comment.getId());
            userIds.add(comment.getAuthorId());
            if (comment.getReplyToUserId() != null) {
                userIds.add(comment.getReplyToUserId());
            }
        });
        repliesByRoot.values().forEach(replies -> replies.forEach(reply -> {
            userIds.add(reply.getAuthorId());
            if (reply.getReplyToUserId() != null) {
                userIds.add(reply.getReplyToUserId());
            }
        }));
        rows.forEach(row -> repliesByRoot.getOrDefault(row.getId(), List.of()).stream()
                .limit(REPLY_PREVIEW_LIMIT)
                .forEach(reply -> commentIds.add(reply.getId())));
        Map<Long, UserBrief> briefs = userService.findBriefs(userIds);
        Map<Long, Integer> myVotes = loadMyVotes(commentIds, viewerId);

        return rows.stream()
                .map(row -> {
                    List<QuestionComment> all = repliesByRoot.getOrDefault(row.getId(), List.of());
                    List<QuestionCommentView> previews = all.stream()
                            .limit(REPLY_PREVIEW_LIMIT)
                            .map(reply -> toView(reply, briefs, List.of(), 0, myVotes))
                            .toList();
                    return toView(row, briefs, previews, all.size(), myVotes);
                })
                .toList();
    }

    /** 一次批量查询查看者在当前页所有评论（顶级 + 预览回复 / 回复页）的投票状态；游客或空列表直接返回空 map */
    private Map<Long, Integer> loadMyVotes(List<Long> commentIds, Long viewerId) {
        if (viewerId == null || commentIds.isEmpty()) {
            return Map.of();
        }
        List<QuestionCommentVote> votes = questionCommentVoteMapper.selectList(
                new LambdaQueryWrapper<QuestionCommentVote>()
                        .in(QuestionCommentVote::getQuestionCommentId, commentIds)
                        .eq(QuestionCommentVote::getUserId, viewerId));
        Map<Long, Integer> result = new HashMap<>(votes.size());
        for (QuestionCommentVote vote : votes) {
            result.put(vote.getQuestionCommentId(), vote.getValue());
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
    private Map<Long, List<QuestionComment>> loadReplies(Collection<Long> rootIds, Long viewerId,
                                                         List<Long> blockedIds) {
        LambdaQueryWrapper<QuestionComment> wrapper = new LambdaQueryWrapper<QuestionComment>()
                .in(QuestionComment::getRootId, rootIds);
        ContentVisibility.applyCommentAuthorVisible(wrapper, viewerId);
        if (blockedIds != null && !blockedIds.isEmpty()) {
            // 预览前 3 条与 replyCount 都基于这份结果，必须同口径排除互黑作者
            wrapper.notIn(QuestionComment::getAuthorId, blockedIds);
        }
        List<QuestionComment> replies = questionCommentMapper.selectList(wrapper
                .orderByAsc(QuestionComment::getCreatedAt)
                .orderByAsc(QuestionComment::getId));
        return replies.stream().collect(Collectors.groupingBy(QuestionComment::getRootId,
                LinkedHashMap::new, Collectors.toList()));
    }

    private QuestionCommentView toView(QuestionComment comment, Map<Long, UserBrief> briefs,
                                       List<QuestionCommentView> replies, int replyCount,
                                       Map<Long, Integer> myVotes) {
        int upvoteCount = comment.getUpvoteCount() == null ? 0 : comment.getUpvoteCount();
        int downvoteCount = comment.getDownvoteCount() == null ? 0 : comment.getDownvoteCount();
        return new QuestionCommentView(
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

    private static PostAuthorResponse toAuthor(Map<Long, UserBrief> briefs, Long userId) {
        UserBrief brief = briefs.get(userId);
        return brief == null
                ? new PostAuthorResponse(userId, null, null, null, null)
                : new PostAuthorResponse(brief.id(), brief.username(), brief.nickname(),
                        brief.avatarUrl(), brief.role());
    }

    private static QuestionCommentView.ReplyToUser toReplyToUser(Map<Long, UserBrief> briefs, Long userId) {
        if (userId == null) {
            return null;
        }
        UserBrief brief = briefs.get(userId);
        return new QuestionCommentView.ReplyToUser(userId, brief == null ? null : brief.nickname());
    }
}
