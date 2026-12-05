package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.api.QuotaType;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.common.util.TextSnippets;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.common.util.MarkdownSummary;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.dto.AnswerCreateRequest;
import com.stellarloft.content.converter.AnswerConverter;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.AnswerReviewItem;
import com.stellarloft.content.dto.AnswerUpdateRequest;
import com.stellarloft.content.vo.AnswerView;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.AnswerCreatedEvent;
import com.stellarloft.content.map.ContentVisibility;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.AnswerService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.entity.AnswerVote;
import com.stellarloft.content.map.AnswerVoteMapper;
import com.stellarloft.content.domain.service.QuestionHotScore;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import com.stellarloft.content.vo.AnswerVoteResponse;

/**
 * 回答服务实现。
 *
 * <p>采纳的写法要点：先在事务内读问题行确认「操作者是提问者」，再切换两条回答的 is_accepted
 * 与问题的 accepted_answer_id，最后发布事件。幂等分支在切换之前返回，
 * 因此重复采纳不会重复加热度，也不会重复通知。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnswerServiceImpl implements AnswerService {

    /** 回答内容长度上限 */
    public static final int MAX_CONTENT_LENGTH = 20_000;

    /** 驳回原因长度上限（review_note 列宽 VARCHAR(255)） */
    public static final int MAX_REVIEW_NOTE = 255;

    /** 待审回答的摘要长度（审核队列展示用） */
    public static final int REVIEW_EXCERPT_LENGTH = 120;

    private final AnswerMapper answerMapper;
    private final QuestionMapper questionMapper;
    private final AnswerVoteMapper answerVoteMapper;
    private final QuestionService questionService;
    private final BoardService boardService;
    private final UserFacade userService;
    private final ApplicationEventPublisher eventPublisher;
    private final SensitiveContentGuard sensitiveWordChecker;
    private final ReviewPolicy reviewPolicy;
    /** @提醒轮次：只在「首次公开可见」的分支调用；提问者作为主接收者被排除 */
    private final MentionService mentionService;
    private final TransactionTemplate transactionTemplate;
    private final ContentQuotaService contentQuotaService;
    private final ContentCascadeDeleteService cascadeDeleteService;
    /** 拉黑扩域（P0）：回答创建 / 驳回重提 / 采纳前的双向拦截，fail-closed */
    private final ContentBlockGuard contentBlockGuard;

    /** 并发锁/死锁瞬态重试上限（仅兜底，统一锁序已从根源消除环路） */
    private static final int LOCK_MAX_ATTEMPTS = 3;

    /** 首次被采纳徽章的编码（qa 在采纳成功后触发授予，不由 evaluate 判定） */
    public static final String BADGE_FIRST_ACCEPTED = "FIRST_ACCEPTED";

    /** myVote 三态（与 AnswerVoteResponse 口径一致） */
    private static final String MY_VOTE_UP = "UP";
    private static final String MY_VOTE_DOWN = "DOWN";
    private static final String MY_VOTE_NONE = "NONE";

    private record LockedQuestion(Question question, Board board) {
    }

    @Override
    public AnswerView create(Long questionId, Long authorId, AnswerCreateRequest request) {
        // 锁定检查与跨服务用户状态 / 配额 / 审核策略判定全部在事务外完成（PERF-01）
        QuestionRef question = questionService.requireAnswerableRef(questionId);
        userService.requireActiveUser(authorId);
        userService.assertCanCreateContent(authorId);
        // 拉黑守卫：事务外 + 配额前。不能回答已双向拉黑的问题作者的问题
        contentBlockGuard.assertNotBlocked(authorId, question.authorId());
        // 每日创作配额（按提交次数计）
        var level = userService.levelOf(authorId);
        String content = normalizeContent(request.contentMarkdown());
        sensitiveWordChecker.assertClean(content);
        boolean review = reviewPolicy.requiresReview(userService.authorSnapshot(authorId));

        Answer saved = transactionTemplate.execute(status -> {
            LockedQuestion locked = lockQuestionWithBoard(questionId);
            Question lockedQuestion = locked.question();
            requirePublishedQuestion(lockedQuestion);
            locked.board().requireActive();
            userService.requireActiveUser(authorId);
            contentQuotaService.reserve(authorId, level, QuotaType.ANSWER);
            Answer answer = new Answer();
            answer.setQuestionId(questionId);
            answer.setAuthorId(authorId);
            answer.setContentMd(content);
            answer.setStatus(review ? Answer.STATUS_PENDING : Answer.STATUS_PUBLISHED);
            answer.setIsAccepted(0);
            answerMapper.insert(answer);

            if (!review) {
                questionMapper.adjustAnswerCount(questionId, 1);
                List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>(2);
                syncCommands.add(new UserInteractionSyncEvent.AdjustAnswerCount(authorId, 1));
                // 声望：问题获得一个公开回答，提问者 +1（自己回答自己的问题不加）
                if (!authorId.equals(question.authorId())) {
                    syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                            question.authorId(), ReputationAction.QUESTION_ANSWERED, "ANSWER", answer.getId()));
                }
                eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
                // 通知素材在事务内确定：接收者恒为提问者（自己回答自己的问题由通知服务跳过）
                eventPublisher.publishEvent(new AnswerCreatedEvent(question.id(), question.title(), answer.getId(),
                        authorId, question.authorId()));
            }
            logDecision("回答创建", answer.getId(), authorId, answer.getStatus(), review);
            return requireAnswerRow(answer.getId());
        });

        if (!review) {
            // @提醒：事务提交后解析，避免持库连接等待 findActiveUserIdsByUsernames Feign
            mentionService.onAnswerPublished(question.id(), saved.getId(), authorId,
                    question.title(), content, question.authorId());
        }
        return toView(saved);
    }

    @Override
    public AnswerView update(Long answerId, Long operatorId, AnswerUpdateRequest request) {
        userService.requireActiveUser(operatorId);
        userService.assertCanCreateContent(operatorId);
        Answer pre = requireAnswerRow(answerId);
        assertEditableBy(pre, operatorId);
        String content = normalizeContent(request.contentMarkdown());
        sensitiveWordChecker.assertClean(content);

        boolean preRejected = Answer.STATUS_REJECTED.equals(pre.getStatus());
        if (preRejected) {
            // 驳回重提等价于「重新发表回答」：与 create 同口径校验问题作者。
            // 已 PUBLISHED 的勘误编辑放行——那是对既有内容的修订，不是新的骚扰入口
            QuestionRef question = questionService.requirePublishedRef(pre.getQuestionId());
            contentBlockGuard.assertNotBlocked(operatorId, question.authorId());
        }
        boolean preReview = preRejected && reviewPolicy.requiresReview(userService.authorSnapshot(operatorId));

        record UpdateOutcome(Answer saved, Question publishedQuestion, boolean review) {
        }

        UpdateOutcome outcome = transactionTemplate.execute(status -> {
            // 统一「先板块、再问题、最后回答」锁序，串行化编辑与审核/删除/采纳的状态迁移
            LockedQuestion locked = lockQuestionWithBoard(pre.getQuestionId());
            Question question = locked.question();
            Answer answer = requireAnswerForUpdate(answerId);
            assertEditableBy(answer, operatorId);
            boolean wasRejected = Answer.STATUS_REJECTED.equals(answer.getStatus());
            if (wasRejected) {
                requirePublishedQuestion(question);
                locked.board().requireActive();
                userService.requireActiveUser(operatorId);
            }
            boolean review = wasRejected && preReview;
            if (wasRejected) {
                answer.setStatus(review ? Answer.STATUS_PENDING : Answer.STATUS_PUBLISHED);
                answer.setReviewNote(null);
            }
            answer.setContentMd(content);
            answer.setLastEditedAt(LocalDateTime.now());
            answerMapper.updateById(answer);
            if (wasRejected) {
                // REJECTED 重提重置审核周期：note 与 reviewed_at 都显式 set NULL（updateById 跳过 null 字段）
                answerMapper.update(null, new LambdaUpdateWrapper<Answer>()
                        .eq(Answer::getId, answerId)
                        .set(Answer::getReviewNote, null)
                        .set(Answer::getReviewedAt, null));
            }

            Question publishedQuestion = null;
            if (wasRejected && !review) {
                // 重新提交直接公开：从未计过数，一次性 +1 并通知提问者
                publishedQuestion = question;
                questionMapper.adjustAnswerCount(question.getId(), 1);
                List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>(2);
                syncCommands.add(new UserInteractionSyncEvent.AdjustAnswerCount(answer.getAuthorId(), 1));
                if (!answer.getAuthorId().equals(question.getAuthorId())) {
                    syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                            question.getAuthorId(), ReputationAction.QUESTION_ANSWERED, "ANSWER", answer.getId()));
                }
                eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
                eventPublisher.publishEvent(new AnswerCreatedEvent(question.getId(), question.getTitle(),
                        answer.getId(), operatorId, question.getAuthorId()));
            }
            logDecision("回答编辑", answerId, operatorId, answer.getStatus(), review);
            return new UpdateOutcome(requireAnswerRow(answerId), publishedQuestion, review);
        });

        if (outcome.publishedQuestion() != null) {
            Question question = outcome.publishedQuestion();
            mentionService.onAnswerPublished(question.getId(), answerId, operatorId,
                    question.getTitle(), content, question.getAuthorId());
        }
        return toView(outcome.saved());
    }

    @Override
    public void delete(Long answerId, Long operatorId) {
        userService.requireActiveUser(operatorId);
        Answer pre = requireAnswerRow(answerId);
        assertDeletableBy(pre, operatorId);

        transactionTemplate.executeWithoutResult(status -> {
            // 统一「先板块、再问题、最后回答」锁序，避免与并发采纳产生死锁（ERR-01）
            Question question = lockQuestionWithBoard(pre.getQuestionId()).question();
            Answer answer = requireAnswerForUpdate(answerId);
            assertDeletableBy(answer, operatorId);

            List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>();
            // 已采纳的回答被删除：问题回到未解决状态，并扣掉采纳的 50 热度
            if (answer.getIsAccepted() != null && answer.getIsAccepted() == 1) {
                questionMapper.clearAcceptedAnswer(question.getId());
                questionMapper.adjustHotScore(question.getId(), -QuestionHotScore.ACCEPT_WEIGHT);
                syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                        answer.getAuthorId(), ReputationAction.ANSWER_ACCEPT_CANCELED, "ANSWER", answerId));
                // 采纳榜解耦：已采纳回答被删除 → 作者被采纳数 -1
                syncCommands.add(new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(
                        answer.getAuthorId(), -1));
            }

            // 只有 PUBLISHED / HIDDEN 曾计入：待审/未通过的删除不动任何计数（只删行）
            boolean counted = Answer.STATUS_PUBLISHED.equals(answer.getStatus())
                    || Answer.STATUS_HIDDEN.equals(answer.getStatus());
            boolean wasVisible = Answer.STATUS_PUBLISHED.equals(answer.getStatus());
            cascadeDeleteService.deleteAnswer(answerId);
            if (wasVisible) {
                questionMapper.adjustAnswerCount(question.getId(), -1);
            }
            if (counted) {
                syncCommands.add(new UserInteractionSyncEvent.AdjustAnswerCount(answer.getAuthorId(), -1));
                addRevokeUpvotesCommand(syncCommands, answer);
            }
            // 声望：删除前为 PUBLISHED 的回答曾给提问者 +1，回扣 -1（自答从未加过，不回扣）
            if (Answer.STATUS_PUBLISHED.equals(answer.getStatus())
                    && !answer.getAuthorId().equals(question.getAuthorId())) {
                syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                        question.getAuthorId(), ReputationAction.QUESTION_ANSWER_RETRACTED, "ANSWER", answerId));
            }
            if (!syncCommands.isEmpty()) {
                eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
            }
            log.info("回答删除: answerId={}, operatorId={}, counted={}", answerId, operatorId, counted);
        });
    }

    @Override
    public AnswerView accept(Long answerId, Long operatorId) {
        // 与其余 11 处写入口对齐：采纳也是写操作，同样要求账号可用（原先漏了这一步）
        userService.requireActiveUser(operatorId);
        Answer pre = requireAnswerRow(answerId);
        assertAcceptableStatus(pre);
        // 权限与可见性必须排在拉黑之前：否则「非提问者」与「隐藏问题下的回答」这两个非法入口，
        // 会因为先查拉黑而拿到 409（拉黑）/ 403 / 404 三种可区分的结果——第三方能借此探测
        // 「某个回答的作者是否拉黑了我」，是一条跨用户的隐私侧信道。
        QuestionRef questionRef = questionService.requirePublishedRef(pre.getQuestionId());
        if (!questionRef.authorId().equals(operatorId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "只有提问者可以采纳回答");
        }
        // 拉黑守卫：事务外。避免「互黑却强制颁发 15 声望 + FIRST_ACCEPTED 徽章」的矛盾状态
        contentBlockGuard.assertNotBlocked(operatorId, pre.getAuthorId());
        userService.requireActiveUser(pre.getAuthorId());
        Long questionId = pre.getQuestionId();

        Answer accepted = executeWithDeadlockRetry(() -> transactionTemplate.execute(status -> {
            // 锁顺序铁律（ERR-01）：先锁板块，再锁问题主行，串行化同问题下所有采纳/切换/删帖
            LockedQuestion locked = lockQuestionWithBoard(questionId);
            Question question = locked.question();
            locked.board().requireActive();
            Long previousAcceptedId = question.getAcceptedAnswerId();
            Answer answer;
            Answer previous = null;
            if (previousAcceptedId != null && previousAcceptedId < answerId) {
                previous = answerMapper.selectByIdForUpdate(previousAcceptedId);
                answer = requireAnswerForUpdate(answerId);
            } else {
                answer = requireAnswerForUpdate(answerId);
                if (previousAcceptedId != null && !previousAcceptedId.equals(answerId)) {
                    previous = answerMapper.selectByIdForUpdate(previousAcceptedId);
                }
            }
            if (!pre.getAuthorId().equals(answer.getAuthorId()) || !questionId.equals(answer.getQuestionId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "回答状态已变化，请重试");
            }
            assertAcceptableStatus(answer);
            if (!Question.STATUS_PUBLISHED.equals(question.getStatus())) {
                throw new BizException(ErrorCode.NOT_FOUND, "问题不存在");
            }
            if (!question.getAuthorId().equals(operatorId)) {
                throw new BizException(ErrorCode.FORBIDDEN, "只有提问者可以采纳回答");
            }
            // 持锁状态下二次幂等判断：已采纳就是这条 → 直接返回，不重复加热度、声望或通知
            if (answerId.equals(question.getAcceptedAnswerId())) {
                return answer;
            }

            List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>(3);
            if (previousAcceptedId != null) {
                answerMapper.setAccepted(previousAcceptedId, 0);
                questionMapper.adjustHotScore(question.getId(), -QuestionHotScore.ACCEPT_WEIGHT);
                if (previous != null) {
                    syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                            previous.getAuthorId(), ReputationAction.ANSWER_ACCEPT_CANCELED,
                            "ANSWER", previousAcceptedId));
                    // 采纳榜解耦：旧采纳回答的作者被采纳数 -1（与下一条 +1 成对，同一作者净变化为 0）
                    syncCommands.add(new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(
                            previous.getAuthorId(), -1));
                }
            }
            answerMapper.setAccepted(answerId, 1);
            questionMapper.adjustHotScore(question.getId(), QuestionHotScore.ACCEPT_WEIGHT);
            questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                    .eq(Question::getId, question.getId())
                    .set(Question::getAcceptedAnswerId, answerId));

            // 采纳榜解耦：新采纳回答的作者被采纳数 +1（identity 只读本地计数，不再跨库 JOIN t_answer）
            syncCommands.add(new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(
                    answer.getAuthorId(), 1));

            // 声望 +15 与「首次被采纳」徽章在提交后异步同步到 identity-service
            syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                    answer.getAuthorId(), ReputationAction.ANSWER_ACCEPTED, "ANSWER", answerId));
            syncCommands.add(new UserInteractionSyncEvent.AwardBadge(
                    answer.getAuthorId(), BADGE_FIRST_ACCEPTED));
            eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
            eventPublisher.publishEvent(new AnswerAcceptedEvent(question.getId(), question.getTitle(), answerId,
                    operatorId, answer.getAuthorId()));

            log.info("回答采纳: answerId={}, questionId={}, operatorId={}, previousAcceptedId={}",
                    answerId, question.getId(), operatorId, previousAcceptedId);
            answer.setIsAccepted(1);
            return answer;
        }));
        return toViewForViewer(accepted, operatorId);
    }

    @Override
    public PageResult<AnswerView> pageByQuestion(Long questionId, int page, int pageSize, String sort) {
        return pageByQuestionForViewer(questionId, page, pageSize, sort, null);
    }

    @Override
    public PageResult<AnswerView> pageByQuestionForViewer(Long questionId, int page, int pageSize, String sort,
                                                          Long viewerId) {
        // 问题不可见 → 回答列表同样 404（潜规则：问题不可见则回答不可见）
        questionService.requirePublishedRef(questionId, viewerId);

        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);
        QueryWrapper<Answer> wrapper = new QueryWrapper<>();
        wrapper.eq("question_id", questionId);
        applyPublicAuthorVisibility(wrapper, viewerId);
        if (!blockedIds.isEmpty()) {
            wrapper.notIn("author_id", blockedIds);
        }
        if (viewerId != null) {
            // PUBLISHED + 查看者本人的待审/未通过回答（作者自己看得到，带状态与 reviewNote）；
            // 隐藏对作者同样不可见，不在本人可见范围内
            wrapper.and(w -> w.eq("status", Answer.STATUS_PUBLISHED)
                    .or(w2 -> w2.eq("author_id", viewerId)
                            .in("status", Answer.STATUS_PENDING, Answer.STATUS_REJECTED)));
        } else {
            wrapper.eq("status", Answer.STATUS_PUBLISHED);
        }
        if ("newest".equalsIgnoreCase(sort)) {
            wrapper.orderByDesc("created_at").orderByDesc("id");
        } else if ("oldest".equalsIgnoreCase(sort)) {
            wrapper.orderByAsc("created_at").orderByAsc("id");
        } else {
            // default（第十七轮行为变更）：采纳置顶 → 得分降序 → 时间升序。
            // 得分是 (upvote_count - downvote_count) 计算列，Lambda 不能表达两列差；
            // MyBatis-Plus 对字符串列原样拼接不转义，表达式括号必须写全
            wrapper.orderByDesc("is_accepted")
                    .orderByDesc("(upvote_count - downvote_count)")
                    .orderByAsc("created_at")
                    .orderByAsc("id");
        }
        Page<Answer> result = answerMapper.selectPage(new Page<>(page, pageSize), wrapper);

        // 一次批量取作者摘要（禁止 N+1）
        List<Long> authorIds = result.getRecords().stream().map(Answer::getAuthorId).distinct().toList();
        Map<Long, UserBrief> briefs = userService.findBriefs(authorIds);
        // 一次批量查查看者投票（禁 N+1）；游客恒 NONE；uk_answer_user 前缀 answer_id，一页最多 50 行
        Map<Long, Integer> myVotes = new HashMap<>();
        if (viewerId != null && !result.getRecords().isEmpty()) {
            List<Long> answerIds = result.getRecords().stream().map(Answer::getId).toList();
            for (AnswerVote vote : answerVoteMapper.selectList(new LambdaQueryWrapper<AnswerVote>()
                    .in(AnswerVote::getAnswerId, answerIds)
                    .eq(AnswerVote::getUserId, viewerId))) {
                myVotes.put(vote.getAnswerId(), vote.getValue());
            }
        }
        List<AnswerView> views = result.getRecords().stream()
                .map(row -> toView(row, briefs.get(row.getAuthorId()), myVoteOf(myVotes.get(row.getId()))))
                .toList();
        return new PageResult<>(views, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public AnswerRef voteRef(Long answerId) {
        // 投票只触达公开内容：requireAnswer 已挡掉 HIDDEN / PENDING / REJECTED / 已删（第十七轮）
        return toRef(requireAnswer(answerId));
    }

    // ===== 回答评论轮次新增 =====

    @Override
    public AnswerRef publishedRef(Long answerId) {
        // 与 voteRef / reportRef 同一可见性口径：requireAnswer 挡掉 HIDDEN / PENDING / REJECTED / 已删
        return toRef(requireAnswer(answerId));
    }

    @Override
    public void adjustCommentCount(Long answerId, int delta) {
        // 回答已删除时 SQL 影响 0 行，静默返回：孤儿评论的管理员删除不应因此失败
        answerMapper.adjustCommentCount(answerId, delta);
    }

    // ===== 治理域轮次新增 =====

    @Override
    public AnswerRef reportRef(Long answerId) {
        // requireAnswer 已挡掉 HIDDEN 与已删除：举报只能触达公开回答
        return toRef(requireAnswer(answerId));
    }

    @Override
    public AnswerRef adminRef(Long answerId) {
        return toRef(requireAnswerRow(answerId));
    }

    @Override
    public void setHidden(Long answerId, boolean hidden) {
        Answer pre = requireAnswerRow(answerId);
        transactionTemplate.executeWithoutResult(status -> {
            // 统一先锁板块、再锁问题主行、最后锁回答，消除与采纳流程间的交叉锁序（ERR-01）
            LockedQuestion locked = lockQuestionWithBoard(pre.getQuestionId());
            Question question = locked.question();
            Answer answer = requireAnswerForUpdate(answerId);
            if (hidden && !Answer.STATUS_PUBLISHED.equals(answer.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有公开回答可以隐藏");
            }
            if (!hidden && !Answer.STATUS_HIDDEN.equals(answer.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有已隐藏回答可以恢复");
            }
            if (!hidden) {
                requirePublishedQuestion(question);
                locked.board().requireActive();
                userService.requireActiveUser(answer.getAuthorId());
            }
            answerMapper.update(null, new LambdaUpdateWrapper<Answer>()
                    .eq(Answer::getId, answerId)
                    .set(Answer::getStatus, hidden ? Answer.STATUS_HIDDEN : Answer.STATUS_PUBLISHED));
            questionMapper.adjustAnswerCount(answer.getQuestionId(), hidden ? -1 : 1);

            List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>(2);
            if (!answer.getAuthorId().equals(question.getAuthorId())) {
                syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                        question.getAuthorId(),
                        hidden ? ReputationAction.QUESTION_ANSWER_RETRACTED : ReputationAction.QUESTION_ANSWERED,
                        "ANSWER", answerId));
            }
            syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                    answer.getAuthorId(),
                    hidden ? ReputationAction.CONTENT_HIDDEN : ReputationAction.CONTENT_RESTORED,
                    "ANSWER", answerId));
            eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
            log.info("回答隐藏变更: answerId={}, questionId={}, hidden={}", answerId, answer.getQuestionId(), hidden);
        });
    }

    @Override
    public void moderateDelete(Long answerId) {
        Answer pre = requireAnswerRow(answerId);
        transactionTemplate.executeWithoutResult(status -> {
            Question question = lockQuestionWithBoard(pre.getQuestionId()).question();
            Answer answer = requireAnswerForUpdate(answerId);
            boolean wasVisible = Answer.STATUS_PUBLISHED.equals(answer.getStatus());

            List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>();
            // 已采纳的回答被删除：无论是否隐藏都要清空采纳标记并扣回 50，避免悬空采纳破坏热度不变式
            if (answer.getIsAccepted() != null && answer.getIsAccepted() == 1) {
                questionMapper.clearAcceptedAnswer(answer.getQuestionId());
                questionMapper.adjustHotScore(answer.getQuestionId(), -QuestionHotScore.ACCEPT_WEIGHT);
                syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                        answer.getAuthorId(), ReputationAction.ANSWER_ACCEPT_CANCELED, "ANSWER", answerId));
                // 采纳榜解耦：已采纳回答被管理员删除 → 作者被采纳数 -1
                syncCommands.add(new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(
                        answer.getAuthorId(), -1));
            }

            cascadeDeleteService.deleteAnswer(answerId);
            if (wasVisible) {
                questionMapper.adjustAnswerCount(answer.getQuestionId(), -1);
            }
            if (Answer.STATUS_PUBLISHED.equals(answer.getStatus())
                    || Answer.STATUS_HIDDEN.equals(answer.getStatus())) {
                syncCommands.add(new UserInteractionSyncEvent.AdjustAnswerCount(answer.getAuthorId(), -1));
            }
            if (wasVisible) {
                if (!answer.getAuthorId().equals(question.getAuthorId())) {
                    syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                            question.getAuthorId(), ReputationAction.QUESTION_ANSWER_RETRACTED, "ANSWER", answerId));
                }
                syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                        answer.getAuthorId(), ReputationAction.CONTENT_DELETED, "ANSWER", answerId));
            }
            if (Answer.STATUS_PUBLISHED.equals(answer.getStatus())
                    || Answer.STATUS_HIDDEN.equals(answer.getStatus())) {
                addRevokeUpvotesCommand(syncCommands, answer);
            }
            if (!syncCommands.isEmpty()) {
                eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
            }
            log.info("回答管理员删除: answerId={}, questionId={}, wasVisible={}",
                    answerId, answer.getQuestionId(), wasVisible);
        });
    }

    // ===== 审核运营轮次新增：待审队列与通过/驳回 =====

    @Override
    public PageResult<AnswerReviewItem> reviewPage(int page, int pageSize) {
        LambdaQueryWrapper<Answer> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Answer::getStatus, Answer.STATUS_PENDING);
        // 待审队列：先提交先审
        wrapper.orderByAsc(Answer::getCreatedAt).orderByAsc(Answer::getId);
        Page<Answer> result = answerMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(toReviewItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public int countPendingReview() {
        Long count = answerMapper.selectCount(new LambdaQueryWrapper<Answer>()
                .eq(Answer::getStatus, Answer.STATUS_PENDING));
        return Math.toIntExact(count == null ? 0 : count);
    }

    @Override
    public void approveReview(Long answerId) {
        Answer pre = requireAnswerRow(answerId);
        record ApprovedOutcome(Question question, Answer answer) {
        }
        ApprovedOutcome outcome = transactionTemplate.execute(status -> {
            LockedQuestion locked = lockQuestionWithBoard(pre.getQuestionId());
            Question question = locked.question();
            Answer answer = requireAnswerForUpdate(answerId);
            // 幂等防线：仅 PENDING 可通过，重复调用 → 20005，绝不重复加计数
            if (!Answer.STATUS_PENDING.equals(answer.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有待审核回答可以通过审核");
            }
            requirePublishedQuestion(question);
            locked.board().requireActive();
            userService.requireActiveUser(answer.getAuthorId());
            LocalDateTime reviewedAt = LocalDateTime.now();
            answerMapper.update(null, new LambdaUpdateWrapper<Answer>()
                    .eq(Answer::getId, answerId)
                    .set(Answer::getStatus, Answer.STATUS_PUBLISHED)
                    .set(Answer::getReviewedAt, reviewedAt)
                    .set(Answer::getReviewNote, null));
            questionMapper.adjustAnswerCount(answer.getQuestionId(), 1);
            List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>(2);
            syncCommands.add(new UserInteractionSyncEvent.AdjustAnswerCount(answer.getAuthorId(), 1));
            if (!answer.getAuthorId().equals(question.getAuthorId())) {
                syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                        question.getAuthorId(), ReputationAction.QUESTION_ANSWERED, "ANSWER", answerId));
            }
            eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
            eventPublisher.publishEvent(new AnswerCreatedEvent(question.getId(), question.getTitle(),
                    answer.getId(), answer.getAuthorId(), question.getAuthorId()));
            log.info("回答审核通过: answerId={}, questionId={}, authorId={}",
                    answerId, answer.getQuestionId(), answer.getAuthorId());
            return new ApprovedOutcome(question, answer);
        });

        mentionService.onAnswerPublished(outcome.question().getId(), outcome.answer().getId(),
                outcome.answer().getAuthorId(), outcome.question().getTitle(),
                outcome.answer().getContentMd(), outcome.question().getAuthorId());
    }

    @Override
    @Transactional
    public void rejectReview(Long answerId, String note) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_REVIEW_NOTE) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请填写驳回原因（1-255 字）");
        }
        Answer pre = requireAnswerRow(answerId);
        lockQuestionWithBoard(pre.getQuestionId());
        Answer answer = requireAnswerForUpdate(answerId);
        if (!Answer.STATUS_PENDING.equals(answer.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有待审核回答可以驳回");
        }
        answer.setStatus(Answer.STATUS_REJECTED);
        answer.setReviewNote(trimmed);
        answer.setReviewedAt(LocalDateTime.now());
        // 驳回不动任何计数（PENDING 期间从未计入）
        answerMapper.updateById(answer);
        log.info("回答审核驳回: answerId={}, questionId={}, authorId={}",
                answerId, answer.getQuestionId(), answer.getAuthorId());
    }

    @Override
    public com.stellarloft.content.vo.AppealRestoreOutcome approveRejectedFromAppeal(Long answerId) {
        Answer pre = requireAnswerRow(answerId);
        record RestoreOutcome(Answer answer, com.stellarloft.content.vo.AppealRestoreOutcome outcome) {
        }
        RestoreOutcome result = transactionTemplate.execute(status -> {
            LockedQuestion locked = lockQuestionWithBoard(pre.getQuestionId());
            Question question = locked.question();
            Answer answer = requireAnswerForUpdate(answerId);
            // 幂等：已恢复发布直接返回 ALREADY_RESTORED，不报错、不重复计数/声望
            if (Answer.STATUS_PUBLISHED.equals(answer.getStatus())) {
                return new RestoreOutcome(answer, com.stellarloft.content.vo.AppealRestoreOutcome.ALREADY_RESTORED);
            }
            if (!Answer.STATUS_REJECTED.equals(answer.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "仅被驳回的回答可通过申诉恢复发布");
            }
            requirePublishedQuestion(question);
            locked.board().requireActive();
            userService.requireActiveUser(answer.getAuthorId());
            LocalDateTime reviewedAt = LocalDateTime.now();
            answerMapper.update(null, new LambdaUpdateWrapper<Answer>()
                    .eq(Answer::getId, answerId)
                    .set(Answer::getStatus, Answer.STATUS_PUBLISHED)
                    .set(Answer::getReviewedAt, reviewedAt)
                    .set(Answer::getReviewNote, null));
            questionMapper.adjustAnswerCount(answer.getQuestionId(), 1);
            // 口径与 approveReview 一致，但故意不发 QUESTION_ANSWERED 声望事件——
            // 避免「审核通过 + 申诉通过」两次加分（见 approveRejectedFromAppeal 的接口文档）。
            eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                    new UserInteractionSyncEvent.AdjustAnswerCount(answer.getAuthorId(), 1))));
            log.info("申诉通过恢复发布: answerId={}, questionId={}, authorId={}",
                    answerId, answer.getQuestionId(), answer.getAuthorId());
            return new RestoreOutcome(answer, com.stellarloft.content.vo.AppealRestoreOutcome.RESTORED);
        });

        if (result.outcome() == com.stellarloft.content.vo.AppealRestoreOutcome.RESTORED) {
            Question question = requireQuestionRow(pre.getQuestionId());
            mentionService.onAnswerPublished(question.getId(), answerId, result.answer().getAuthorId(),
                    question.getTitle(), result.answer().getContentMd(), question.getAuthorId());
        }
        return result.outcome();
    }

    // ===== 内部辅助 =====

    /** 取未删除的回答行（含 HIDDEN，供治理动作使用）；不存在/已删除 → 20004 */
    private Answer requireAnswerRow(Long answerId) {
        return Optional.ofNullable(answerMapper.selectById(answerId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "回答不存在"));
    }

    /** 写路径统一用锁定读取；调用方必须先锁问题行，保持「先问题后回答」锁序。 */
    private Answer requireAnswerForUpdate(Long answerId) {
        return Optional.ofNullable(answerMapper.selectByIdForUpdate(answerId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "回答不存在"));
    }

    private static AnswerRef toRef(Answer answer) {
        return AnswerConverter.toRef(answer);
    }

    /** 取未删除且公开的回答；不存在/已删除/HIDDEN → 20004 */
    private Answer requireAnswer(Long answerId) {
        Answer answer = Optional.ofNullable(answerMapper.selectVisibleById(answerId, null))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "回答不存在"));
        if (!Answer.STATUS_PUBLISHED.equals(answer.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "回答不存在");
        }
        return answer;
    }

    /** 取问题行（含已逻辑删除？否：selectById 自带 deleted=0）；不存在 → 20004 */
    private Question requireQuestionRow(Long questionId) {
        return Optional.ofNullable(questionMapper.selectById(questionId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "问题不存在"));
    }

    /** 以悲观排他锁（FOR UPDATE）取问题行；调用方必须先锁板块，保持「板块→问题→回答」锁序。 */
    private Question requireQuestionForUpdate(Long questionId) {
        return Optional.ofNullable(questionMapper.selectByIdForUpdate(questionId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "问题不存在"));
    }

    private LockedQuestion lockQuestionWithBoard(Long questionId) {
        Question preview = requireQuestionRow(questionId);
        Board board = boardService.requireByIdForUpdate(preview.getBoardId());
        Question question = requireQuestionForUpdate(questionId);
        if (!board.getId().equals(question.getBoardId())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
        }
        return new LockedQuestion(question, board);
    }

    private static void requirePublishedQuestion(Question question) {
        if (!Question.STATUS_PUBLISHED.equals(question.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "问题不存在");
        }
    }

    private static void applyPublicAuthorVisibility(QueryWrapper<Answer> wrapper, Long viewerId) {
        String publishedQuestion = "EXISTS (SELECT 1 FROM t_question pq WHERE pq.id = question_id "
                + "AND pq.deleted = 0 AND pq.status = 'PUBLISHED')";
        String answerAuthor = "NOT EXISTS (SELECT 1 FROM t_content_user_projection au WHERE au.user_id = author_id "
                + "AND (au.deleted = 1 OR au.status IN ('BANNED','DISABLED')))";
        String questionAuthor = "NOT EXISTS (SELECT 1 FROM t_question q "
                + "JOIN t_content_user_projection qu ON qu.user_id = q.author_id "
                + "WHERE q.id = question_id AND q.deleted = 0 "
                + "AND (qu.deleted = 1 OR qu.status IN ('BANNED','DISABLED')))";
        wrapper.apply(publishedQuestion);
        if (viewerId == null) {
            wrapper.apply(answerAuthor).apply(questionAuthor);
        } else {
            wrapper.apply("(" + answerAuthor + " OR author_id = {0})", viewerId)
                    .apply("(" + questionAuthor + " OR question_id IN "
                            + "(SELECT id FROM t_question WHERE author_id = {0} AND deleted = 0))", viewerId);
        }
    }

    private static void assertAcceptableStatus(Answer answer) {
        if (Answer.STATUS_PENDING.equals(answer.getStatus()) || Answer.STATUS_REJECTED.equals(answer.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "回答审核中，暂不可采纳");
        }
        if (!Answer.STATUS_PUBLISHED.equals(answer.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "回答不存在");
        }
    }

    private static void assertEditableBy(Answer answer, Long operatorId) {
        if (Answer.STATUS_PENDING.equals(answer.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容审核中，暂不可编辑");
        }
        if (Answer.STATUS_HIDDEN.equals(answer.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "回答不存在");
        }
        if (!answer.getAuthorId().equals(operatorId)) {
            if (!Answer.STATUS_PUBLISHED.equals(answer.getStatus())) {
                throw new BizException(ErrorCode.NOT_FOUND, "回答不存在");
            }
            throw new BizException(ErrorCode.FORBIDDEN, "只有作者可以编辑该回答");
        }
    }

    private static void assertDeletableBy(Answer answer, Long operatorId) {
        if (Answer.STATUS_HIDDEN.equals(answer.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "回答不存在");
        }
        if (!answer.getAuthorId().equals(operatorId)) {
            if (!Answer.STATUS_PUBLISHED.equals(answer.getStatus())) {
                throw new BizException(ErrorCode.NOT_FOUND, "回答不存在");
            }
            throw new BizException(ErrorCode.FORBIDDEN, "只有作者可以删除该回答");
        }
    }

    private static <T> T executeWithDeadlockRetry(Supplier<T> action) {
        for (int attempt = 1; attempt <= LOCK_MAX_ATTEMPTS; attempt++) {
            try {
                return action.get();
            } catch (CannotAcquireLockException e) {
                if (attempt >= LOCK_MAX_ATTEMPTS) {
                    throw e;
                }
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw new IllegalStateException("unreachable");
    }

    /** 内容归一化：trim 后 1-20000（与 DTO 校验口径一致，Service 侧保持健壮） */
    private String normalizeContent(String raw) {
        String content = raw == null ? "" : raw.trim();
        if (!StringUtils.hasText(content)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "回答内容不能为空");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "回答内容最多 20000 个字符");
        }
        return content;
    }

    private AnswerView toView(Answer answer) {
        UserBrief author = userService.findBriefs(List.of(answer.getAuthorId())).get(answer.getAuthorId());
        return toView(answer, author, MY_VOTE_NONE);
    }

    /** 单条视图带查看者：accept 的操作者是提问者，可能投过票（单条查询，非 N+1 场景） */
    private AnswerView toViewForViewer(Answer answer, Long viewerId) {
        UserBrief author = userService.findBriefs(List.of(answer.getAuthorId())).get(answer.getAuthorId());
        String myVote = MY_VOTE_NONE;
        if (viewerId != null) {
            AnswerVote vote = answerVoteMapper.selectOne(new LambdaQueryWrapper<AnswerVote>()
                    .eq(AnswerVote::getAnswerId, answer.getId())
                    .eq(AnswerVote::getUserId, viewerId));
            myVote = myVoteOf(vote == null ? null : vote.getValue());
        }
        return toView(answer, author, myVote);
    }

    private AnswerView toView(Answer answer, UserBrief author, String myVote) {
        PostAuthorResponse authorResponse = toAuthorResponse(author, answer.getAuthorId());
        int up = answer.getUpvoteCount() == null ? 0 : answer.getUpvoteCount();
        int down = answer.getDownvoteCount() == null ? 0 : answer.getDownvoteCount();
        int commentCount = answer.getCommentCount() == null ? 0 : answer.getCommentCount();
        return new AnswerView(
                answer.getId(),
                answer.getQuestionId(),
                answer.getContentMd(),
                authorResponse,
                answer.getIsAccepted() != null && answer.getIsAccepted() == 1,
                answer.getCreatedAt(),
                answer.getUpdatedAt(),
                answer.getLastEditedAt(),
                answer.getStatus(),
                answer.getReviewNote(),
                up,
                down,
                up - down,
                myVote,
                commentCount);
    }

    private static String myVoteOf(Integer value) {
        if (value == null) {
            return MY_VOTE_NONE;
        }
        return value == 1 ? MY_VOTE_UP : MY_VOTE_DOWN;
    }

    /** 删除追回：-(2 × 赞同数) 由服务端按库内计数计算，不接受前端数值；反对不进账本无追回（取舍 185） */
    private static void addRevokeUpvotesCommand(List<UserInteractionSyncEvent.Command> syncCommands, Answer answer) {
        int upvotes = answer.getUpvoteCount() == null ? 0 : answer.getUpvoteCount();
        if (upvotes <= 0) {
            return;
        }
        syncCommands.add(new UserInteractionSyncEvent.RevokeAnswerInteractions(
                answer.getAuthorId(), answer.getId(), upvotes));
    }

    private static PostAuthorResponse toAuthorResponse(UserBrief author, Long fallbackAuthorId) {
        if (author == null) {
            return new PostAuthorResponse(fallbackAuthorId, null, null, null, null);
        }
        return new PostAuthorResponse(author.id(), author.username(), author.nickname(),
                author.avatarUrl(), author.role());
    }

    /** 审核决策日志：只打决策 / 模式 / 作者，不打印内容 */
    private void logDecision(String scene, Long answerId, Long authorId, String status, boolean review) {
        log.info("{}: answerId={}, authorId={}, status={}, reviewDecision={}, mode={}",
                scene, answerId, authorId, status, review ? "pending" : "publish", reviewPolicy.mode());
    }

    /** 批量组装待审回答队列项：问题与作者各查一次（禁止 N+1） */
    private List<AnswerReviewItem> toReviewItems(List<Answer> answers) {
        if (answers.isEmpty()) {
            return List.of();
        }
        Map<Long, Question> questions = questionMapper.selectBatchIds(
                        answers.stream().map(Answer::getQuestionId).distinct().toList())
                .stream()
                .collect(java.util.stream.Collectors.toMap(Question::getId, question -> question));
        Map<Long, UserBrief> briefs = userService.findBriefs(
                answers.stream().map(Answer::getAuthorId).distinct().toList());
        return answers.stream()
                .map(answer -> {
                    Question question = questions.get(answer.getQuestionId());
                    return new AnswerReviewItem(answer.getId(), answer.getQuestionId(),
                            question == null ? null : question.getTitle(),
                            TextSnippets.of(MarkdownSummary.of(answer.getContentMd()), REVIEW_EXCERPT_LENGTH),
                            toAuthorResponse(briefs.get(answer.getAuthorId()), answer.getAuthorId()),
                            answer.getCreatedAt());
                })
                .toList();
    }
}
