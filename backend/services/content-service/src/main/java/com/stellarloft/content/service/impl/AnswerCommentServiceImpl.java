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
import com.stellarloft.content.dto.AnswerCommentCreateRequest;
import com.stellarloft.content.converter.AnswerCommentConverter;
import com.stellarloft.content.vo.AnswerCommentRef;
import com.stellarloft.content.vo.AnswerCommentView;
import com.stellarloft.content.entity.AnswerComment;
import com.stellarloft.content.event.AnswerCommentCreatedEvent;
import com.stellarloft.content.map.AnswerCommentMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.AnswerCommentService;
import com.stellarloft.content.entity.AnswerCommentVote;
import com.stellarloft.content.map.AnswerCommentVoteMapper;
import com.stellarloft.content.map.ContentVisibility;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.service.AnswerService;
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
 * 回答评论服务实现。
 *
 * <p>关键约束：
 * <ul>
 *   <li>回答与问题都必须公开：隐藏 / 待审 / 未通过 / 已删回答、不可见问题一律 20004</li>
 *   <li>锁定问题只拦新提交，不拦阅读（沿用「锁定只拦新提交」口径）</li>
 *   <li>回复的 rootId 统一归并到顶级评论，展示层永远只有两级</li>
 *   <li>回复与作者信息全部批量查询（root_id IN / findBriefs），禁止逐条查库</li>
 *   <li>删除顶级评论级联删除回复，计数 delta 用删除前查出的回复数（1 + replyCount）</li>
 *   <li>回答评论不进声望账本，也不动问题热度</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnswerCommentServiceImpl implements AnswerCommentService {

    /** 内容长度上限（与 t_answer_comment.content VARCHAR(1000) 对齐，按码点计） */
    public static final int MAX_CONTENT_LENGTH = 1000;

    /** 每条顶级评论预览的回复条数 */
    public static final int REPLY_PREVIEW_LIMIT = 3;

    private static final String VOTE_UP = "UP";
    private static final String VOTE_DOWN = "DOWN";
    private static final String VOTE_NONE = "NONE";

    private final AnswerCommentMapper answerCommentMapper;
    private final AnswerService answerService;
    private final QuestionService questionService;
    private final UserFacade userService;
    /** 只复用频控接口，不依赖评论实体（qa.comment 禁止 import comment.entity / mapper / service） */
    private final CommentRateLimiter commentRateLimiter;
    private final ApplicationEventPublisher eventPublisher;
    private final SensitiveContentGuard sensitiveWordChecker;
    /** 回答评论是纯文本，按纯文本规则解析 @ */
    private final MentionService mentionService;
    private final AnswerCommentVoteMapper answerCommentVoteMapper;
    private final TransactionTemplate transactionTemplate;
    private final ContentQuotaService contentQuotaService;
    private final ContentCascadeDeleteService cascadeDeleteService;
    /** 拉黑扩域（P0）：回答评论 / 回复创建前的双向拦截，fail-closed */
    private final ContentBlockGuard contentBlockGuard;

    @Override
    public AnswerCommentView create(Long answerId, Long authorId, AnswerCommentCreateRequest request) {
        // 可见性、跨服务用户信息与配额校验均留在本地事务外（PERF-01）
        AnswerRef answerRef = answerService.publishedRef(answerId);
        QuestionRef question = questionService.requireAnswerableRef(answerRef.questionId());
        UserBrief actor = userService.requireActiveUser(authorId);
        userService.assertCanCreateContent(authorId);
        // 拉黑守卫：事务外 + 配额前。校验回答作者与被回复评论作者；
        // 刻意不连坐 question.authorId()——第三方回答下的正常讨论不应因提问者的私人恩怨被误伤
        AnswerComment parentPreview = request.parentId() == null ? null : requireComment(request.parentId());
        if (parentPreview != null && !parentPreview.getAnswerId().equals(answerId)) {
            // 跨回答回复：按「评论不存在」处理，不泄漏其他回答的评论
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        contentBlockGuard.assertNotBlocked(authorId, answerRef.authorId(),
                parentPreview == null ? null : parentPreview.getAuthorId());
        // 每日创作配额（按提交次数计）
        var level = userService.levelOf(authorId);
        String content = normalizeContent(request.content());
        sensitiveWordChecker.assertClean(content);
        contentQuotaService.checkAvailable(authorId, level, QuotaType.COMMENT);
        commentRateLimiter.tryAcquire(authorId);

        record CreatedAnswerComment(AnswerComment saved, Long parentAuthorId) {
        }

        CreatedAnswerComment created = transactionTemplate.execute(status -> {
            contentQuotaService.reserve(authorId, level, QuotaType.COMMENT);
            AnswerComment parent = null;
            if (request.parentId() != null) {
                parent = requireComment(request.parentId());
                if (!parent.getAnswerId().equals(answerId)) {
                    // 跨回答回复：按「评论不存在」处理，不泄漏其他回答的评论
                    throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
                }
            }

            AnswerComment comment = new AnswerComment();
            comment.setAnswerId(answerId);
            comment.setAuthorId(authorId);
            comment.setContent(content);
            if (parent != null) {
                // 回复的回复：root 仍取父评论所属的顶级评论，展示层不会出现第三层
                comment.setRootId(parent.getRootId() == null ? parent.getId() : parent.getRootId());
                comment.setParentId(parent.getId());
                comment.setReplyToUserId(parent.getAuthorId());
            }
            answerCommentMapper.insert(comment);
            // 计数同事务调整
            answerService.adjustCommentCount(answerId, 1);

            // 通知素材：接收者在事务内确定（顶级 → 回答作者；回复 → 被回复者）
            Long recipientId = parent == null ? answerRef.authorId() : parent.getAuthorId();
            eventPublisher.publishEvent(new AnswerCommentCreatedEvent(answerId, question.id(), question.title(),
                    recipientId, authorId, comment.getId(), parent != null));

            log.info("回答评论创建: commentId={}, answerId={}, authorId={}, reply={}",
                    comment.getId(), answerId, authorId, parent != null);
            return new CreatedAnswerComment(requireComment(comment.getId()),
                    parent == null ? null : parent.getAuthorId());
        });

        // @提醒查人在事务提交后执行，避免持库连接等待 Feign
        Long recipientId = created.parentAuthorId() == null ? answerRef.authorId() : created.parentAuthorId();
        mentionService.onAnswerCommentCreated(question.id(), answerId, created.saved().getId(), authorId,
                question.title(), content, recipientId);

        Map<Long, UserBrief> briefs = new LinkedHashMap<>();
        briefs.put(actor.id(), actor);
        if (created.parentAuthorId() != null) {
            briefs.putAll(userService.findBriefs(List.of(created.parentAuthorId())));
        }
        return toView(created.saved(), briefs, List.of(), 0, Map.of());
    }

    @Override
    public PageResult<AnswerCommentView> pageRootComments(Long answerId, int page, int pageSize,
                                                          String sort, Long viewerId) {
        // 回答 / 问题不可见则评论不可见；锁定问题不拦阅读
        AnswerRef answer = answerService.publishedRef(answerId);
        questionService.requirePublishedRef(answer.questionId());
        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);

        // 得分列是计算表达式 (upvote_count - downvote_count)，QueryWrapper 字符串列原样拼接不转义，括号写全
        QueryWrapper<AnswerComment> wrapper = new QueryWrapper<>();
        wrapper.eq("answer_id", answerId).isNull("root_id");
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
        Page<AnswerComment> result = answerCommentMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<AnswerCommentView> views = assemble(result.getRecords(), true, viewerId, blockedIds);
        return new PageResult<>(views, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<AnswerCommentView> pageReplies(Long rootId, int page, int pageSize, Long viewerId) {
        AnswerComment root = requireComment(rootId);
        if (root.getRootId() != null) {
            // 只能对顶级评论展开回复
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        AnswerRef answer = answerService.publishedRef(root.getAnswerId());
        questionService.requirePublishedRef(answer.questionId());
        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);
        if (root.getAuthorId() != null && blockedIds.contains(root.getAuthorId())) {
            // 父评论已因互黑隐藏：不再返回其回复，避免泄漏孤儿回复
            return new PageResult<>(List.of(), 0, page, pageSize);
        }

        LambdaQueryWrapper<AnswerComment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AnswerComment::getRootId, rootId);
        ContentVisibility.applyCommentAuthorVisible(wrapper, viewerId);
        if (!blockedIds.isEmpty()) {
            wrapper.notIn(AnswerComment::getAuthorId, blockedIds);
        }
        wrapper.orderByAsc(AnswerComment::getCreatedAt).orderByAsc(AnswerComment::getId);
        Page<AnswerComment> result = answerCommentMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<AnswerCommentView> views = assemble(result.getRecords(), false, viewerId, blockedIds);
        return new PageResult<>(views, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public void delete(Long commentId, Long operatorId) {
        requireComment(commentId);
        // 禁言用户仍可删自己的评论：只用 requireActiveUser，不调 assertCanCreateContent
        userService.requireActiveUser(operatorId);

        transactionTemplate.executeWithoutResult(status -> {
            AnswerComment comment = requireCommentForUpdate(commentId);
            if (!comment.getAuthorId().equals(operatorId)) {
                // 非评论作者：只有该回答的作者可以删。回答已删 / 不可见时无法判定 → 20004
                AnswerRef answer = answerService.publishedRef(comment.getAnswerId());
                questionService.requirePublishedRef(answer.questionId());
                if (!answer.authorId().equals(operatorId)) {
                    throw new BizException(ErrorCode.FORBIDDEN, "无权限删除该评论");
                }
            }

            int delta = cascadeDelete(comment);
            answerService.adjustCommentCount(comment.getAnswerId(), delta);
            log.info("回答评论删除: commentId={}, operatorId={}, delta={}", commentId, operatorId, delta);
        });
    }

    @Override
    public AnswerCommentRef voteRef(Long commentId) {
        AnswerComment comment = requireComment(commentId);
        // 与 reportRef 同口径：评论未删 + 回答 PUBLISHED + 问题 PUBLISHED；锁定问题不拦投票
        AnswerRef answer = answerService.publishedRef(comment.getAnswerId());
        questionService.requirePublishedRef(answer.questionId());
        return toRef(comment, answer.questionId());
    }

    // ===== 治理域入口 =====

    @Override
    public AnswerCommentRef reportRef(Long commentId) {
        AnswerComment comment = requireComment(commentId);
        // 回答隐藏 / 待审 / 未通过 / 已删、问题不可见时，其评论同样不可举报
        AnswerRef answer = answerService.publishedRef(comment.getAnswerId());
        questionService.requirePublishedRef(answer.questionId());
        return toRef(comment, answer.questionId());
    }

    @Override
    public AnswerCommentRef adminRef(Long commentId) {
        AnswerComment comment = requireComment(commentId);
        Long questionId = null;
        try {
            questionId = answerService.adminRef(comment.getAnswerId()).questionId();
        } catch (BizException e) {
            // 只在回答行已删除（孤儿评论）时发生：计数与级联仍要能跑，不阻断管理员删除
            if (e.getErrorCode() != ErrorCode.NOT_FOUND) {
                throw e;
            }
        }
        return toRef(comment, questionId);
    }

    @Override
    @Transactional
    public void moderateDelete(Long commentId) {
        AnswerComment comment = requireCommentForUpdate(commentId);
        // 跳过作者与回答作者校验，但级联与计数口径与作者删除完全一致
        int delta = cascadeDelete(comment);
        answerService.adjustCommentCount(comment.getAnswerId(), delta);
        log.info("回答评论管理员删除: commentId={}, answerId={}, delta={}",
                commentId, comment.getAnswerId(), delta);
    }

    // ===== 内部辅助 =====

    /**
     * 逻辑删除评论并返回计数 delta：顶级评论级联删除回复，delta = -(1 + replyCount)；回复 delta = -1。
     *
     * <p>必须先统计再删除：MyBatis-Plus 的逻辑删除会让后续 selectCount 自动带 deleted = 0。
     */
    private int cascadeDelete(AnswerComment comment) {
        return -cascadeDeleteService.deleteAnswerComment(comment.getId());
    }

    private static AnswerCommentRef toRef(AnswerComment comment, Long questionId) {
        return AnswerCommentConverter.toRef(comment, questionId);
    }

    /** 取未删除的评论；不存在/已删除 → 20004 */
    private AnswerComment requireComment(Long commentId) {
        return Optional.ofNullable(answerCommentMapper.selectById(commentId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
    }

    /**
     * 删除路径锁定读。回复必须先锁顶级评论，再锁自身，避免「删根评论」与「删回复」
     * 交叉持有行锁；同一评论重复删除在拿到锁后自然变成 404，不再重复扣计数。
     */
    private AnswerComment requireCommentForUpdate(Long commentId) {
        AnswerComment pre = requireComment(commentId);
        if (pre.getRootId() == null) {
            return Optional.ofNullable(answerCommentMapper.selectByIdForUpdate(commentId))
                    .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
        }
        Optional.ofNullable(answerCommentMapper.selectByIdForUpdate(pre.getRootId()))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "评论不存在"));
        return Optional.ofNullable(answerCommentMapper.selectByIdForUpdate(commentId))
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
     */
    private List<AnswerCommentView> assemble(List<AnswerComment> rows, boolean withReplies, Long viewerId,
                                             List<Long> blockedIds) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<AnswerComment>> repliesByRoot = withReplies
                ? loadReplies(rows.stream().map(AnswerComment::getId).toList(), viewerId, blockedIds)
                : Map.of();

        // 一次批量取昵称：评论作者 + 被回复者（replyToUser 只展示昵称）
        // 注意：163 走 withReplies=false，rows 本身就是回复，被回复者不在 repliesByRoot 里，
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
                    List<AnswerComment> all = repliesByRoot.getOrDefault(row.getId(), List.of());
                    List<AnswerCommentView> previews = all.stream()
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
        List<AnswerCommentVote> votes = answerCommentVoteMapper.selectList(
                new LambdaQueryWrapper<AnswerCommentVote>()
                        .in(AnswerCommentVote::getAnswerCommentId, commentIds)
                        .eq(AnswerCommentVote::getUserId, viewerId));
        Map<Long, Integer> result = new HashMap<>(votes.size());
        for (AnswerCommentVote vote : votes) {
            result.put(vote.getAnswerCommentId(), vote.getValue());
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
    private Map<Long, List<AnswerComment>> loadReplies(Collection<Long> rootIds, Long viewerId,
                                                       List<Long> blockedIds) {
        LambdaQueryWrapper<AnswerComment> wrapper = new LambdaQueryWrapper<AnswerComment>()
                .in(AnswerComment::getRootId, rootIds);
        ContentVisibility.applyCommentAuthorVisible(wrapper, viewerId);
        if (blockedIds != null && !blockedIds.isEmpty()) {
            // 预览前 3 条与 replyCount 都基于这份结果，必须同口径排除互黑作者
            wrapper.notIn(AnswerComment::getAuthorId, blockedIds);
        }
        List<AnswerComment> replies = answerCommentMapper.selectList(wrapper
                .orderByAsc(AnswerComment::getCreatedAt)
                .orderByAsc(AnswerComment::getId));
        return replies.stream().collect(Collectors.groupingBy(AnswerComment::getRootId,
                LinkedHashMap::new, Collectors.toList()));
    }

    private AnswerCommentView toView(AnswerComment comment, Map<Long, UserBrief> briefs,
                                     List<AnswerCommentView> replies, int replyCount,
                                     Map<Long, Integer> myVotes) {
        int upvoteCount = comment.getUpvoteCount() == null ? 0 : comment.getUpvoteCount();
        int downvoteCount = comment.getDownvoteCount() == null ? 0 : comment.getDownvoteCount();
        return new AnswerCommentView(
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

    private static AnswerCommentView.ReplyToUser toReplyToUser(Map<Long, UserBrief> briefs, Long userId) {
        if (userId == null) {
            return null;
        }
        UserBrief brief = briefs.get(userId);
        return new AnswerCommentView.ReplyToUser(userId, brief == null ? null : brief.nickname());
    }
}
