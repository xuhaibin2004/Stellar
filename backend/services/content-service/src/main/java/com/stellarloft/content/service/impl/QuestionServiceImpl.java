package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.api.QuotaType;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.converter.QuestionConverter;
import com.stellarloft.content.vo.BoardRef;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.common.util.MarkdownSummary;
import com.stellarloft.common.util.SqlLikeSupport;
import com.stellarloft.content.domain.service.TagNames;
import com.stellarloft.content.vo.QuestionAdminRef;
import com.stellarloft.content.dto.QuestionCreateRequest;
import com.stellarloft.content.vo.QuestionDetailResponse;
import com.stellarloft.content.vo.QuestionListItemResponse;
import com.stellarloft.content.dto.query.QuestionListQuery;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.vo.QuestionReviewItem;
import com.stellarloft.content.dto.QuestionUpdateRequest;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.entity.QuestionTag;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.ContentVisibility;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionTagMapper;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.service.QuestionViewService;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.support.FollowingTagFilter;
import com.stellarloft.content.domain.service.QuestionHotScore;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 问题服务实现。
 *
 * <p>与帖子服务刻意保持一致的写法（原子计数 SQL、差集调整、批量组装），
 * 但状态机更简单：提问即发布，没有草稿与「发布」步骤（审核域轮次起命中策略时落 PENDING）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionServiceImpl implements QuestionService {

    /** 问题标签上限（与帖子一致） */
    public static final int MAX_TAGS = 5;

    /** 正文长度上限（与 DTO 校验、docs 口径一致） */
    public static final int MAX_CONTENT_LENGTH = 50_000;

    /** 标题长度区间 */
    public static final int TITLE_MIN = 5;
    public static final int TITLE_MAX = 120;

    /** 驳回原因长度上限（review_note 列宽 VARCHAR(255)） */
    public static final int MAX_REVIEW_NOTE = 255;

    private final QuestionMapper questionMapper;
    private final QuestionTagMapper questionTagMapper;
    private final AnswerMapper answerMapper;
    private final BoardService boardService;
    private final TagService tagService;
    /** @标签关注轮次（V52）：只看我关注标签的问题列表用，只读调用 */
    private final TagFollowService tagFollowService;
    private final UserFacade userService;
    private final QuestionViewService questionViewService;
    private final SensitiveContentGuard sensitiveWordChecker;
    private final ReviewPolicy reviewPolicy;
    /** @提醒轮次：只在「首次公开可见」的分支调用 */
    private final MentionService mentionService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final ContentQuotaService contentQuotaService;
    private final ContentCascadeDeleteService cascadeDeleteService;

    @Override
    public QuestionDetailResponse create(Long authorId, QuestionCreateRequest request) {
        // 跨服务用户守卫 / 配额等级 / 审核策略判定全部在本地写事务之外执行（PERF-01）
        userService.requireActiveUser(authorId);
        userService.assertCanCreateContent(authorId);
        // 每日创作配额（按提交次数计）
        var level = userService.levelOf(authorId);
        sensitiveWordChecker.assertClean(request.title(), request.contentMarkdown());
        BoardRef board = boardService.requireActiveRef(request.boardId());
        List<String> tagNames = normalizeAndValidate(request.title(), request.contentMarkdown(),
                request.tagNames());
        // 先审后发判定：命中则 PENDING（标签关联照写便于审核预览，但计数全部不动，取舍见 README）
        boolean review = reviewPolicy.requiresReview(userService.authorSnapshot(authorId));

        record CreatedQuestion(Question saved, List<TagRef> tags) {
        }

        CreatedQuestion created = transactionTemplate.execute(status -> {
            boardService.requireByIdForUpdate(request.boardId()).requireActive();
            userService.requireActiveUser(authorId);
            contentQuotaService.reserve(authorId, level, QuotaType.QUESTION);
            Question question = new Question();
            question.setAuthorId(authorId);
            question.setBoardId(board.id());
            question.setTitle(request.title().trim());
            question.setContentMd(request.contentMarkdown());
            question.setSummary(MarkdownSummary.of(request.contentMarkdown()));
            question.setStatus(review ? Question.STATUS_PENDING : Question.STATUS_PUBLISHED);
            question.setIsPinned(0);
            question.setIsFeatured(0);
            question.setIsLocked(0);
            question.setAnswerCount(0);
            question.setViewCount(0);
            question.setHotScore(0);
            questionMapper.insert(question);

            List<TagRef> tags = saveTags(question.getId(), tagNames, Set.of());

            // 板块与标签计数同一事务调整，提问者计数提交后异步同步；PENDING 不计
            if (!review) {
                eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                        new UserInteractionSyncEvent.AdjustQuestionCount(authorId, 1))));
                boardService.adjustQuestionCount(board.id(), 1);
                adjustTagCounts(tags, 1);
            }
            logDecision("问题创建", question.getId(), authorId, question.getStatus(), review);
            return new CreatedQuestion(requireQuestionRow(question.getId()), tags);
        });

        if (!review) {
            // @提醒：提交后解析查人，避免持库连接等待 Feign
            mentionService.onQuestionPublished(created.saved().getId(), authorId,
                    created.saved().getTitle(), created.saved().getContentMd());
        }
        return toDetail(created.saved(), created.tags());
    }

    @Override
    public QuestionDetailResponse update(Long questionId, Long operatorId, QuestionUpdateRequest request) {
        userService.requireActiveUser(operatorId);
        userService.assertCanCreateContent(operatorId);
        sensitiveWordChecker.assertClean(request.title(), request.contentMarkdown());
        Question pre = requireOwnedQuestion(questionId, operatorId);
        // 审核中不可编辑：防止「审核看到的是 A、通过后变成 B」
        if (Question.STATUS_PENDING.equals(pre.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容审核中，暂不可编辑");
        }
        List<String> tagNames = normalizeAndValidate(request.title(), request.contentMarkdown(),
                request.tagNames());
        boolean preRejected = Question.STATUS_REJECTED.equals(pre.getStatus());
        boolean preReview = preRejected && reviewPolicy.requiresReview(userService.authorSnapshot(operatorId));

        record UpdatedQuestion(Question saved, List<TagRef> tags, boolean newlyPublished) {
        }

        UpdatedQuestion updated = transactionTemplate.execute(status -> {
            Map<Long, Board> boards = lockBoards(pre.getBoardId(), request.boardId());
            Question question = requireQuestionForUpdate(questionId);
            assertBoardUnchanged(pre.getBoardId(), question.getBoardId());
            assertOwnedQuestion(question, operatorId);
            if (Question.STATUS_PENDING.equals(question.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容审核中，暂不可编辑");
            }
            if (!boards.containsKey(question.getBoardId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
            }
            boolean wasPublished = Question.STATUS_PUBLISHED.equals(question.getStatus());
            boolean wasRejected = Question.STATUS_REJECTED.equals(question.getStatus());
            Long oldBoardId = question.getBoardId();
            List<TagRef> oldTags = loadTags(questionId);

            // 板块规则：留在原板块（即使已停用）允许保存；重提或换到新板块必须是启用板块
            Board board = boards.get(request.boardId());
            if (wasRejected || !oldBoardId.equals(board.getId())) {
                board.requireActive();
            }
            if (wasRejected) {
                userService.requireActiveUser(operatorId);
            }

            boolean review = wasRejected && preReview;
            if (wasRejected) {
                question.setStatus(review ? Question.STATUS_PENDING : Question.STATUS_PUBLISHED);
                question.setReviewNote(null);
            }

            question.setBoardId(board.getId());
            question.setTitle(request.title().trim());
            question.setContentMd(request.contentMarkdown());
            question.setSummary(MarkdownSummary.of(request.contentMarkdown()));
            question.setLastEditedAt(LocalDateTime.now());
            questionMapper.updateById(question);
            if (wasRejected) {
                questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                        .eq(Question::getId, questionId)
                        .set(Question::getReviewNote, null)
                        .set(Question::getReviewedAt, null));
            }

            // 编辑场景的保留集合：该问题当前已关联的标签 ID（含已停用）。必须在 replaceTags 删除之前取，
            // 否则先删后插会让「原本就有」的信息丢失，停用标签会被误判成新选标签。
            // 但「驳回重提」是一次新的发布动作，必须按新内容强校验（与上面的 board.requireActive() 同口径）：
            // 否则可以先把标签挂到被驳回的问题上，等管理员停用该标签后再重提，绕过 I4（停用标签不能被新内容使用）。
            Set<Long> retainableTagIds = wasRejected ? Set.of() : currentTagIds(questionId);
            List<TagRef> newTags = replaceTags(questionId, tagNames, retainableTagIds);
            boolean newlyPublished = false;
            if (wasPublished) {
                if (!oldBoardId.equals(board.getId())) {
                    boardService.adjustQuestionCount(oldBoardId, -1);
                    boardService.adjustQuestionCount(board.getId(), 1);
                }
                adjustTagDiff(oldTags, newTags);
            } else if (wasRejected && !review) {
                eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                        new UserInteractionSyncEvent.AdjustQuestionCount(operatorId, 1))));
                boardService.adjustQuestionCount(board.getId(), 1);
                adjustTagCounts(newTags, 1);
                newlyPublished = true;
            }
            logDecision("问题编辑", questionId, operatorId, question.getStatus(), review);
            return new UpdatedQuestion(requireQuestionRow(questionId), newTags, newlyPublished);
        });

        if (updated.newlyPublished()) {
            mentionService.onQuestionPublished(questionId, operatorId,
                    updated.saved().getTitle(), updated.saved().getContentMd());
        }
        return toDetail(updated.saved(), updated.tags());
    }

    @Override
    public void delete(Long questionId, Long operatorId) {
        userService.requireActiveUser(operatorId);
        Question pre = requireOwnedQuestion(questionId, operatorId);
        transactionTemplate.executeWithoutResult(status -> {
            // 统一「先板块、再问题、最后回答」锁序（ERR-01）
            boardService.requireByIdForUpdate(pre.getBoardId());
            Question question = requireQuestionForUpdate(questionId);
            assertBoardUnchanged(pre.getBoardId(), question.getBoardId());
            assertOwnedQuestion(question, operatorId);
            cascadeDelete(question, operatorId, List.of());
        });
    }

    /**
     * 删除问题（作者删除与管理员删除共用）：在已持问题主行排他锁的前提下级联逻辑删除回答并回落计数。
     */
    private void cascadeDelete(Question question, Long operatorId,
                               List<UserInteractionSyncEvent.Command> extraSyncCommands) {
        Long questionId = question.getId();
        List<Answer> answers = answerMapper.selectList(new LambdaQueryWrapper<Answer>()
                .select(Answer::getId, Answer::getAuthorId, Answer::getStatus, Answer::getUpvoteCount)
                .eq(Answer::getQuestionId, questionId));
        int totalAnswers = answers.size();
        int visibleAnswers = (int) answers.stream()
                .filter(answer -> Answer.STATUS_PUBLISHED.equals(answer.getStatus()))
                .count();
        Map<Long, Long> countedAnswersByAuthor = answers.stream()
                .filter(answer -> Answer.STATUS_PUBLISHED.equals(answer.getStatus())
                        || Answer.STATUS_HIDDEN.equals(answer.getStatus()))
                .collect(Collectors.groupingBy(Answer::getAuthorId, Collectors.counting()));

        List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>();
        for (Answer answer : answers) {
            if (Answer.STATUS_PUBLISHED.equals(answer.getStatus())
                    && !answer.getAuthorId().equals(question.getAuthorId())) {
                syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                        question.getAuthorId(), ReputationAction.QUESTION_ANSWER_RETRACTED,
                        "ANSWER", answer.getId()));
            }
        }
        if (question.getAcceptedAnswerId() != null) {
            answers.stream()
                    .filter(answer -> answer.getId().equals(question.getAcceptedAnswerId()))
                    .findFirst()
                    .ifPresent(accepted -> {
                        syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                                accepted.getAuthorId(), ReputationAction.ANSWER_ACCEPT_CANCELED,
                                "ANSWER", accepted.getId()));
                        // 采纳榜解耦：问题删除会级联删除其采纳回答 → 作者被采纳数 -1
                        syncCommands.add(new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(
                                accepted.getAuthorId(), -1));
                    });
        }
        for (Answer answer : answers) {
            if ((Answer.STATUS_PUBLISHED.equals(answer.getStatus())
                    || Answer.STATUS_HIDDEN.equals(answer.getStatus()))
                    && answer.getUpvoteCount() != null && answer.getUpvoteCount() > 0) {
                syncCommands.add(new UserInteractionSyncEvent.RevokeAnswerInteractions(
                        answer.getAuthorId(), answer.getId(), answer.getUpvoteCount()));
            }
        }
        countedAnswersByAuthor.forEach((authorId, count) ->
                syncCommands.add(new UserInteractionSyncEvent.AdjustAnswerCount(authorId, -count.intValue())));

        if (visibleAnswers > 0) {
            questionMapper.adjustAnswerCount(questionId, -visibleAnswers);
        }
        if (question.getAcceptedAnswerId() != null) {
            questionMapper.adjustHotScore(questionId, -QuestionHotScore.ACCEPT_WEIGHT);
        }

        boolean wasPublic = Question.STATUS_PUBLISHED.equals(question.getStatus())
                || Question.STATUS_HIDDEN.equals(question.getStatus());
        if (wasPublic) {
            syncCommands.add(new UserInteractionSyncEvent.AdjustQuestionCount(question.getAuthorId(), -1));
            boardService.adjustQuestionCount(question.getBoardId(), -1);
            for (TagRef tag : loadTags(questionId)) {
                tagService.adjustQuestionCount(tag.id(), -1);
            }
        }
        syncCommands.addAll(extraSyncCommands);
        if (!syncCommands.isEmpty()) {
            eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
        }

        cascadeDeleteService.deleteQuestion(questionId);
        log.info("问题删除: questionId={}, operatorId={}, answers={}, visibleAnswers={}, wasPublic={}",
                questionId, operatorId, totalAnswers, visibleAnswers, wasPublic);
    }

    // ===== 读路径 =====

    @Override
    public PageResult<QuestionListItemResponse> pagePublished(QuestionListQuery query) {
        // 两种「只看关注」互斥：叠加后结果既受作者又受标签约束，语义无法解释
        if (query.following() && query.followingTags()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "following 与 followingTags 不能同时为 true");
        }
        // 关注流 / 关注标签流：查询参数无法被 Security 拦截，必须在这里显式要求登录
        List<Long> followeeIds = null;
        if (query.following() && query.viewerId() == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (query.followingTags() && query.viewerId() == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        // 关注标签流：先取「我关注的启用标签」，为空直接空页（不查库，也不报错）
        List<Long> followedTagIds = null;
        if (query.followingTags()) {
            followedTagIds = tagFollowService.followingActiveTagIds(query.viewerId());
            if (followedTagIds.isEmpty()) {
                return new PageResult<>(List.of(), 0, query.page(), query.pageSize());
            }
        }
        List<Long> blockedIds = query.viewerId() == null
                ? List.of()
                : userService.listBlockedRelationIds(query.viewerId());
        // 指定作者与查看者互黑：公开列表直接空页，避免通过 authorId 探测对方作品
        if (!query.following() && query.authorId() != null && blockedIds.contains(query.authorId())) {
            return new PageResult<>(List.of(), 0, query.page(), query.pageSize());
        }
        if (query.following()) {
            followeeIds = userService.listFolloweeIds(query.viewerId());
            if (followeeIds.isEmpty()) {
                // 没关注任何人 → 空页
                return new PageResult<>(List.of(), 0, query.page(), query.pageSize());
            }
        }

        // 标签过滤：改用参数绑定的 EXISTS 子查询（热标签关联行可能上万，不再把全量 ID 拉进内存再 IN）；
        // 标签不存在 → 20004；EXISTS 天然返回空集，无需提前短路
        if (query.tagId() != null) {
            tagService.requireById(query.tagId());
        }

        // 关键词：剥离通配符后为空（如输入 "%"）→ 空页，避免 LIKE '%%' 放大结果
        boolean keywordProvided = StringUtils.hasText(query.keyword());
        String strippedKeyword = keywordProvided ? SqlLikeSupport.stripWildcards(query.keyword()) : "";
        if (keywordProvided && strippedKeyword.isEmpty()) {
            return new PageResult<>(List.of(), 0, query.page(), query.pageSize());
        }

        LambdaQueryWrapper<Question> wrapper = new LambdaQueryWrapper<>();
        // 列表排除正文大字段 content_md
        wrapper.select(Question.class, info -> !"content_md".equals(info.getColumn()));
        wrapper.eq(Question::getStatus, Question.STATUS_PUBLISHED);
        applyPublicAuthorVisibility(wrapper, query.viewerId());
        if (!blockedIds.isEmpty()) {
            // 关注流也兜底排除残留脏关注：拉黑时已解互关，但历史数据可能尚未清洗
            wrapper.notIn(Question::getAuthorId, blockedIds);
        }
        if (query.boardId() != null) {
            wrapper.eq(Question::getBoardId, query.boardId());
        }
        if (followeeIds != null) {
            // 关注流优先：authorId 与之互斥，避免语义歧义
            wrapper.in(Question::getAuthorId, followeeIds);
        } else if (query.authorId() != null) {
            wrapper.eq(Question::getAuthorId, query.authorId());
        }
        if (query.tagId() != null) {
            wrapper.apply("EXISTS (SELECT 1 FROM t_question_tag qt WHERE qt.question_id = t_question.id AND qt.tag_id = {0})",
                    query.tagId());
        }
        if (followedTagIds != null) {
            // 关注标签流：标签 ID 全部走 {0}..{n} 预编译参数，表名 / 列名是本类写死的常量
            wrapper.apply(FollowingTagFilter.exists("t_question_tag", "question_id", "t_question",
                    followedTagIds.size()), followedTagIds.toArray());
        }
        if (!strippedKeyword.isEmpty()) {
            wrapper.and(w -> w.like(Question::getTitle, strippedKeyword)
                    .or().like(Question::getContentMd, strippedKeyword));
        }
        if (query.answered() != null) {
            if (query.answered()) {
                wrapper.gt(Question::getAnswerCount, 0);
            } else {
                wrapper.eq(Question::getAnswerCount, 0);
            }
        }
        if (query.solved() != null) {
            if (query.solved()) {
                wrapper.isNotNull(Question::getAcceptedAnswerId);
            } else {
                wrapper.isNull(Question::getAcceptedAnswerId);
            }
        }
        // 排序（治理域轮次加入置顶）：
        //   latest → is_pinned DESC, created_at DESC, id DESC
        //   hot    → is_pinned DESC, hot_score DESC（浏览1/回答20/采纳50）, created_at DESC, id DESC
        wrapper.orderByDesc(Question::getIsPinned);
        if ("hot".equalsIgnoreCase(query.sort())) {
            wrapper.orderByDesc(Question::getHotScore);
        }
        wrapper.orderByDesc(Question::getCreatedAt).orderByDesc(Question::getId);

        Page<Question> result = questionMapper.selectPage(new Page<>(query.page(), query.pageSize()), wrapper);
        return new PageResult<>(assembleListItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<QuestionListItemResponse> pageMine(Long authorId, int page, int pageSize) {
        return pageMine(authorId, "ALL", page, pageSize);
    }

    @Override
    public PageResult<QuestionListItemResponse> pageMine(Long authorId, String status, int page, int pageSize) {
        LambdaQueryWrapper<Question> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Question.class, info -> !"content_md".equals(info.getColumn()));
        wrapper.eq(Question::getAuthorId, authorId);
        // HIDDEN 为治理处置：对作者同样不可见；PENDING / REJECTED 是作者自己的待审/未通过，可见
        wrapper.ne(Question::getStatus, Question.STATUS_HIDDEN);
        if (Question.STATUS_PUBLISHED.equals(status) || Question.STATUS_PENDING.equals(status)
                || Question.STATUS_REJECTED.equals(status)) {
            wrapper.eq(Question::getStatus, status);
        }
        // ALL 或未知值不过滤状态
        wrapper.orderByDesc(Question::getCreatedAt).orderByDesc(Question::getId);
        Page<Question> result = questionMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(assembleListItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public QuestionDetailResponse getDetail(Long questionId, Long viewerId, String clientIp) {
        Question question = Optional.ofNullable(questionMapper.selectVisibleById(questionId, viewerId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "问题不存在"));
        if (!Question.STATUS_PUBLISHED.equals(question.getStatus())) {
            // PENDING / REJECTED 仅提问者可见（审核横幅，不记浏览）；HIDDEN 对所有人 404
            boolean owner = viewerId != null && question.getAuthorId().equals(viewerId);
            boolean ownerVisible = owner && (Question.STATUS_PENDING.equals(question.getStatus())
                    || Question.STATUS_REJECTED.equals(question.getStatus()));
            if (!ownerVisible) {
                throw new BizException(ErrorCode.NOT_FOUND, "问题不存在");
            }
            return toDetail(question, loadTags(questionId));
        }
        // 浏览计数按「问题 + 查看者 + 自然日」去重：只有当天首次浏览才 +1
        boolean owner = viewerId != null && question.getAuthorId().equals(viewerId);
        if (viewerId != null && !owner && userService.listBlockedRelationIds(viewerId)
                .contains(question.getAuthorId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "问题不存在");
        }
        boolean counted = questionViewService.recordView(questionId, viewerId, clientIp);
        if (counted) {
            question.setViewCount(question.getViewCount() + 1);
        }
        return toDetail(question, loadTags(questionId));
    }

    @Override
    public QuestionRef requirePublishedRef(Long questionId) {
        return requirePublishedRef(questionId, null);
    }

    @Override
    public QuestionRef requirePublishedRef(Long questionId, Long viewerId) {
        return toRef(requirePublishedQuestion(questionId, viewerId));
    }

    @Override
    public QuestionRef reportRef(Long questionId) {
        return requirePublishedRef(questionId);
    }

    @Override
    public QuestionRef requireAnswerableRef(Long questionId) {
        Question question = requirePublishedQuestion(questionId);
        if (isLocked(question)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "问题已锁定，暂不能回答");
        }
        return toRef(question);
    }

    @Override
    public QuestionAdminRef adminRef(Long questionId) {
        Question question = requireQuestionRow(questionId);
        return new QuestionAdminRef(question.getId(), question.getAuthorId(), question.getTitle(),
                question.getStatus(), isPinned(question), isFeatured(question), isLocked(question));
    }

    @Override
    public PageResult<QuestionListItemResponse> adminPage(String status, String keyword, int page, int pageSize) {
        LambdaQueryWrapper<Question> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Question.class, info -> !"content_md".equals(info.getColumn()));
        if (Question.STATUS_PUBLISHED.equals(status) || Question.STATUS_PENDING.equals(status)
                || Question.STATUS_REJECTED.equals(status) || Question.STATUS_HIDDEN.equals(status)) {
            wrapper.eq(Question::getStatus, status);
        }
        boolean keywordProvided = StringUtils.hasText(keyword);
        String stripped = keywordProvided ? SqlLikeSupport.stripWildcards(keyword) : "";
        if (keywordProvided && stripped.isEmpty()) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }
        if (!stripped.isEmpty()) {
            wrapper.and(w -> w.like(Question::getTitle, stripped).or().like(Question::getContentMd, stripped));
        }
        wrapper.orderByDesc(Question::getCreatedAt).orderByDesc(Question::getId);
        Page<Question> result = questionMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(assembleListItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    @Transactional
    public void setPinned(Long questionId, boolean pinned) {
        requireQuestionForUpdateAndBoard(questionId);
        questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                .eq(Question::getId, questionId)
                .set(Question::getIsPinned, pinned ? 1 : 0));
        log.info("问题置顶变更: questionId={}, pinned={}", questionId, pinned);
    }

    @Override
    @Transactional
    public void setFeatured(Long questionId, boolean featured) {
        requireQuestionForUpdateAndBoard(questionId);
        questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                .eq(Question::getId, questionId)
                .set(Question::getIsFeatured, featured ? 1 : 0));
        log.info("问题加精变更: questionId={}, featured={}", questionId, featured);
    }

    @Override
    @Transactional
    public void setHidden(Long questionId, boolean hidden) {
        Question pre = requireQuestionRow(questionId);
        Board board = boardService.requireByIdForUpdate(pre.getBoardId());
        Question question = requireQuestionForUpdate(questionId);
        assertBoardUnchanged(pre.getBoardId(), question.getBoardId());
        if (hidden && !Question.STATUS_PUBLISHED.equals(question.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有已发布问题可以隐藏");
        }
        if (!hidden && !Question.STATUS_HIDDEN.equals(question.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有已隐藏问题可以恢复");
        }
        if (!hidden) {
            board.requireActive();
            userService.requireActiveUser(question.getAuthorId());
        }
        questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                .eq(Question::getId, questionId)
                .set(Question::getStatus, hidden ? Question.STATUS_HIDDEN : Question.STATUS_PUBLISHED));
        // 声望：隐藏 -5 / 恢复 +5，提交后异步同步到 identity-service
        eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                new UserInteractionSyncEvent.AdjustReputation(
                        question.getAuthorId(),
                        hidden ? ReputationAction.CONTENT_HIDDEN : ReputationAction.CONTENT_RESTORED,
                        "QUESTION", questionId))));
        log.info("问题隐藏变更: questionId={}, hidden={}", questionId, hidden);
    }

    @Override
    @Transactional
    public void setLocked(Long questionId, boolean locked) {
        requireQuestionForUpdateAndBoard(questionId);
        questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                .eq(Question::getId, questionId)
                .set(Question::getIsLocked, locked ? 1 : 0));
        log.info("问题锁定变更: questionId={}, locked={}", questionId, locked);
    }

    @Override
    @Transactional
    public void moderateDelete(Long questionId) {
        Question pre = requireQuestionRow(questionId);
        boardService.requireByIdForUpdate(pre.getBoardId());
        // 统一「先板块、再问题、最后回答」锁序（ERR-01）
        Question question = requireQuestionForUpdate(questionId);
        assertBoardUnchanged(pre.getBoardId(), question.getBoardId());
        boolean wasPublished = Question.STATUS_PUBLISHED.equals(question.getStatus());
        List<UserInteractionSyncEvent.Command> extra = wasPublished
                ? List.of(new UserInteractionSyncEvent.AdjustReputation(
                        question.getAuthorId(), ReputationAction.CONTENT_DELETED, "QUESTION", questionId))
                : List.of();
        cascadeDelete(question, null, extra);
    }

    // ===== 审核运营轮次新增：待审队列与通过/驳回 =====

    @Override
    public PageResult<QuestionReviewItem> reviewPage(int page, int pageSize) {
        LambdaQueryWrapper<Question> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Question.class, info -> !"content_md".equals(info.getColumn()));
        wrapper.eq(Question::getStatus, Question.STATUS_PENDING);
        // 待审队列：先提交先审
        wrapper.orderByAsc(Question::getCreatedAt).orderByAsc(Question::getId);
        Page<Question> result = questionMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(toReviewItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public int countPendingReview() {
        Long count = questionMapper.selectCount(new LambdaQueryWrapper<Question>()
                .eq(Question::getStatus, Question.STATUS_PENDING));
        return Math.toIntExact(count == null ? 0 : count);
    }

    @Override
    public void approveReview(Long questionId) {
        Question pre = requireQuestionRow(questionId);
        Question approved = transactionTemplate.execute(status -> {
            Board board = boardService.requireByIdForUpdate(pre.getBoardId());
            Question question = requireQuestionForUpdate(questionId);
            // 幂等防线：仅 PENDING 可通过，重复调用 → 20005，绝不重复加计数
            if (!Question.STATUS_PENDING.equals(question.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有待审核问题可以通过审核");
            }
            if (!board.getId().equals(question.getBoardId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
            }
            board.requireActive();
            userService.requireActiveUser(question.getAuthorId());
            LocalDateTime reviewedAt = LocalDateTime.now();
            questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                    .eq(Question::getId, questionId)
                    .set(Question::getStatus, Question.STATUS_PUBLISHED)
                    .set(Question::getReviewedAt, reviewedAt)
                    .set(Question::getReviewNote, null));
            // PENDING 期间从未计过数：通过时一次性 +1（提问者提交后异步同步 / 板块与标签同事务）
            eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                    new UserInteractionSyncEvent.AdjustQuestionCount(question.getAuthorId(), 1))));
            boardService.adjustQuestionCount(question.getBoardId(), 1);
            adjustTagCounts(loadTags(questionId), 1);
            log.info("问题审核通过: questionId={}, authorId={}", questionId, question.getAuthorId());
            return question;
        });

        mentionService.onQuestionPublished(questionId, approved.getAuthorId(),
                approved.getTitle(), approved.getContentMd());
    }

    @Override
    @Transactional
    public void rejectReview(Long questionId, String note) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_REVIEW_NOTE) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请填写驳回原因（1-255 字）");
        }
        Question pre = requireQuestionRow(questionId);
        boardService.requireByIdForUpdate(pre.getBoardId());
        Question question = requireQuestionForUpdate(questionId);
        assertBoardUnchanged(pre.getBoardId(), question.getBoardId());
        if (!Question.STATUS_PENDING.equals(question.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有待审核问题可以驳回");
        }
        question.setStatus(Question.STATUS_REJECTED);
        question.setReviewNote(trimmed);
        question.setReviewedAt(LocalDateTime.now());
        // 驳回不动任何计数（PENDING 期间从未计入）
        questionMapper.updateById(question);
        log.info("问题审核驳回: questionId={}, authorId={}", questionId, question.getAuthorId());
    }

    @Override
    public com.stellarloft.content.vo.AppealRestoreOutcome approveRejectedFromAppeal(Long questionId) {
        Question pre = requireQuestionRow(questionId);
        record RestoreOutcome(Question question, com.stellarloft.content.vo.AppealRestoreOutcome outcome) {
        }
        RestoreOutcome result = transactionTemplate.execute(status -> {
            Board board = boardService.requireByIdForUpdate(pre.getBoardId());
            Question question = requireQuestionForUpdate(questionId);
            // 幂等：已恢复发布直接返回 ALREADY_RESTORED，不报错、不重复计数
            if (Question.STATUS_PUBLISHED.equals(question.getStatus())) {
                return new RestoreOutcome(question, com.stellarloft.content.vo.AppealRestoreOutcome.ALREADY_RESTORED);
            }
            if (!Question.STATUS_REJECTED.equals(question.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "仅被驳回的问题可通过申诉恢复发布");
            }
            if (!board.getId().equals(question.getBoardId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
            }
            board.requireActive();
            userService.requireActiveUser(question.getAuthorId());
            LocalDateTime reviewedAt = LocalDateTime.now();
            questionMapper.update(null, new LambdaUpdateWrapper<Question>()
                    .eq(Question::getId, questionId)
                    .set(Question::getStatus, Question.STATUS_PUBLISHED)
                    .set(Question::getReviewedAt, reviewedAt)
                    .set(Question::getReviewNote, null));
            // REJECTED 期间从未计过数：恢复发布时一次性 +1，口径与 approveReview 一致
            eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                    new UserInteractionSyncEvent.AdjustQuestionCount(question.getAuthorId(), 1))));
            boardService.adjustQuestionCount(question.getBoardId(), 1);
            adjustTagCounts(loadTags(questionId), 1);
            log.info("申诉通过恢复发布: questionId={}, authorId={}", questionId, question.getAuthorId());
            return new RestoreOutcome(question, com.stellarloft.content.vo.AppealRestoreOutcome.RESTORED);
        });

        if (result.outcome() == com.stellarloft.content.vo.AppealRestoreOutcome.RESTORED) {
            mentionService.onQuestionPublished(questionId, result.question().getAuthorId(),
                    result.question().getTitle(), result.question().getContentMd());
        }
        return result.outcome();
    }

    @Override
    @Transactional
    public int mergeTagRelations(Long sourceTagId, Long targetTagId) {
        // target 已关联的问题 ID 集合（去重判断用）
        Set<Long> targetQuestionIds = questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                        .eq(QuestionTag::getTagId, targetTagId))
                .stream().map(QuestionTag::getQuestionId).collect(Collectors.toSet());
        int moved = 0;
        // 逐条补插 source 中缺失的关系（ID 由雪花生成；与 target 重复的跳过）
        for (QuestionTag relation : questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                .eq(QuestionTag::getTagId, sourceTagId))) {
            if (!targetQuestionIds.contains(relation.getQuestionId())) {
                QuestionTag merged = new QuestionTag();
                merged.setQuestionId(relation.getQuestionId());
                merged.setTagId(targetTagId);
                questionTagMapper.insert(merged);
                moved++;
            }
        }
        // 删除 source 的全部关联行
        questionTagMapper.delete(new LambdaQueryWrapper<QuestionTag>().eq(QuestionTag::getTagId, sourceTagId));
        log.info("标签问题关系迁移: sourceTagId={}, targetTagId={}, moved={}", sourceTagId, targetTagId, moved);
        return moved;
    }

    // ===== 内部辅助 =====

    /** 取公开可见的问题行：不存在 / 已删除 / HIDDEN 一律 20004 */
    private Question requirePublishedQuestion(Long questionId) {
        return requirePublishedQuestion(questionId, null);
    }

    private Question requirePublishedQuestion(Long questionId, Long viewerId) {
        Question question = Optional.ofNullable(questionMapper.selectVisibleById(questionId, viewerId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "问题不存在"));
        if (!Question.STATUS_PUBLISHED.equals(question.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "问题不存在");
        }
        return question;
    }

    private static QuestionRef toRef(Question question) {
        return QuestionConverter.toRef(question);
    }

    private static boolean isLocked(Question question) {
        return question.getIsLocked() != null && question.getIsLocked() == 1;
    }

    private static boolean isPinned(Question question) {
        return question.getIsPinned() != null && question.getIsPinned() == 1;
    }

    private static boolean isFeatured(Question question) {
        return question.getIsFeatured() != null && question.getIsFeatured() == 1;
    }

    /** 取问题行；不存在/已删除 → 20004 */
    private Question requireQuestionRow(Long questionId) {
        return Optional.ofNullable(questionMapper.selectById(questionId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "问题不存在"));
    }

    /** 以悲观排他锁（FOR UPDATE）取问题行，统一「先问题后回答」锁序（ERR-01） */
    private Question requireQuestionForUpdate(Long questionId) {
        return Optional.ofNullable(questionMapper.selectByIdForUpdate(questionId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "问题不存在"));
    }

    private Question requireQuestionForUpdateAndBoard(Long questionId) {
        Question pre = requireQuestionRow(questionId);
        boardService.requireByIdForUpdate(pre.getBoardId());
        Question locked = requireQuestionForUpdate(questionId);
        assertBoardUnchanged(pre.getBoardId(), locked.getBoardId());
        return locked;
    }

    private static void assertBoardUnchanged(Long expectedBoardId, Long currentBoardId) {
        if (!expectedBoardId.equals(currentBoardId)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
        }
    }

    /** 取问题并校验作者身份：不存在 → 20004；他人的非公开内容（待审/未通过/隐藏）→ 20004（不泄漏存在性）；非作者的公开内容 → 10004 */
    private Question requireOwnedQuestion(Long questionId, Long operatorId) {
        Question question = requireQuestionRow(questionId);
        assertOwnedQuestion(question, operatorId);
        return question;
    }

    private static void assertOwnedQuestion(Question question, Long operatorId) {
        if (Question.STATUS_HIDDEN.equals(question.getStatus())) {
            // 隐藏内容作者也看不到（只有管理员能处置）
            throw new BizException(ErrorCode.NOT_FOUND, "问题不存在");
        }
        if (!question.getAuthorId().equals(operatorId)) {
            if (!Question.STATUS_PUBLISHED.equals(question.getStatus())) {
                // 待审 / 未通过的问题非作者按不存在处理
                throw new BizException(ErrorCode.NOT_FOUND, "问题不存在");
            }
            throw new BizException(ErrorCode.FORBIDDEN, "只有提问者可以操作该问题");
        }
    }

    /** 标签归一化 + 提问/编辑校验（标题 5-120、正文 1-50000、标签 1-5） */
    private List<String> normalizeAndValidate(String title, String contentMarkdown, List<String> rawTags) {
        List<String> tagNames = TagNames.normalize(rawTags, MAX_TAGS);
        String trimmedTitle = title == null ? "" : title.trim();
        if (trimmedTitle.length() < TITLE_MIN || trimmedTitle.length() > TITLE_MAX) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "标题须为 5-120 个字符");
        }
        if (!StringUtils.hasText(contentMarkdown) || contentMarkdown.length() > MAX_CONTENT_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "正文不能为空且不超过 50000 个字符");
        }
        if (tagNames.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请至少添加 1 个标签");
        }
        return tagNames;
    }

    /**
     * 按名称解析/创建标签并建立问题关联。
     *
     * @param retainableTagIds 编辑场景允许保留的已停用标签 ID；提问 / 驳回重提传空集合（强校验全部启用）
     */
    private List<TagRef> saveTags(Long questionId, List<String> tagNames, Set<Long> retainableTagIds) {
        List<TagRef> tags = tagService.findOrCreateRefs(tagNames, retainableTagIds);
        for (TagRef tag : tags) {
            QuestionTag relation = new QuestionTag();
            relation.setQuestionId(questionId);
            relation.setTagId(tag.id());
            questionTagMapper.insert(relation);
        }
        return tags;
    }

    /** 全量覆盖问题标签：先删后插（同一事务） */
    private List<TagRef> replaceTags(Long questionId, List<String> tagNames, Set<Long> retainableTagIds) {
        questionTagMapper.delete(new LambdaQueryWrapper<QuestionTag>().eq(QuestionTag::getQuestionId, questionId));
        return saveTags(questionId, tagNames, retainableTagIds);
    }

    /** 问题当前已关联的标签 ID（编辑时用于「允许保留已停用标签」的判定，必须在先删后插之前取） */
    private Set<Long> currentTagIds(Long questionId) {
        return questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                        .eq(QuestionTag::getQuestionId, questionId))
                .stream().map(QuestionTag::getTagId).collect(Collectors.toSet());
    }

    private static void applyPublicAuthorVisibility(LambdaQueryWrapper<Question> wrapper, Long viewerId) {
        if (viewerId == null) {
            wrapper.apply(ContentVisibility.questionAuthor());
        } else {
            wrapper.apply("(" + ContentVisibility.questionAuthor() + " OR author_id = {0})", viewerId);
        }
    }

    private Map<Long, Board> lockBoards(Long... boardIds) {
        Map<Long, Board> boards = new java.util.LinkedHashMap<>();
        for (Long id : java.util.Arrays.stream(boardIds).distinct().sorted().toList()) {
            boards.put(id, boardService.requireByIdForUpdate(id));
        }
        return boards;
    }

    /** 按关联插入顺序加载问题标签 */
    private List<TagRef> loadTags(Long questionId) {
        List<QuestionTag> relations = questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                .eq(QuestionTag::getQuestionId, questionId)
                .orderByAsc(QuestionTag::getId));
        if (relations.isEmpty()) {
            return List.of();
        }
        List<Long> tagIds = relations.stream().map(QuestionTag::getTagId).toList();
        Map<Long, TagRef> tagMap = tagService.findRefsByIds(tagIds);
        return relations.stream()
                .map(relation -> tagMap.get(relation.getTagId()))
                .filter(Objects::nonNull)
                .toList();
    }

    private void adjustTagCounts(List<TagRef> tags, int delta) {
        for (TagRef tag : tags) {
            tagService.adjustQuestionCount(tag.id(), delta);
        }
    }

    /** 审核决策日志：只打决策 / 模式 / 作者，不打印内容 */
    private void logDecision(String scene, Long questionId, Long authorId, String status, boolean review) {
        log.info("{}: questionId={}, authorId={}, status={}, reviewDecision={}, mode={}",
                scene, questionId, authorId, status, review ? "pending" : "publish", reviewPolicy.mode());
    }

    /** 批量组装待审队列项：板块与作者各查一次（禁止 N+1） */
    private List<QuestionReviewItem> toReviewItems(List<Question> questions) {
        if (questions.isEmpty()) {
            return List.of();
        }
        Map<Long, BoardRef> boards = boardService.findRefsByIds(
                questions.stream().map(Question::getBoardId).distinct().toList());
        Map<Long, UserBrief> authors = userService.findBriefs(
                questions.stream().map(Question::getAuthorId).distinct().toList());
        return questions.stream()
                .map(question -> {
                    BoardRef board = boards.get(question.getBoardId());
                    UserBrief author = authors.get(question.getAuthorId());
                    return new QuestionReviewItem(question.getId(), question.getTitle(), question.getSummary(),
                            board == null ? null : board.name(),
                            author == null
                                    ? new QuestionReviewItem.Author(null, null, null, null)
                                    : new QuestionReviewItem.Author(author.id(), author.nickname(),
                                            author.avatarUrl(), author.role()),
                            question.getCreatedAt());
                })
                .toList();
    }

    /** 标签差集计数：删除的 -1、新增的 +1 */
    private void adjustTagDiff(List<TagRef> oldTags, List<TagRef> newTags) {
        Set<Long> oldIds = oldTags.stream().map(TagRef::id).collect(Collectors.toSet());
        Set<Long> newIds = newTags.stream().map(TagRef::id).collect(Collectors.toSet());
        for (Long id : oldIds) {
            if (!newIds.contains(id)) {
                tagService.adjustQuestionCount(id, -1);
            }
        }
        for (Long id : newIds) {
            if (!oldIds.contains(id)) {
                tagService.adjustQuestionCount(id, 1);
            }
        }
    }

    /** 组装详情响应（单条场景） */
    @Override
    public void adjustCommentCount(Long questionId, int delta) {
        // 问题行不存在（已删除）时 SQL 返回 0，静默忽略——孤儿评论治理删除不报错
        questionMapper.adjustCommentCount(questionId, delta);
    }

    private QuestionDetailResponse toDetail(Question question, List<TagRef> tags) {
        BoardRef board = boardService.findRefsByIds(List.of(question.getBoardId())).get(question.getBoardId());
        UserBrief author = userService.findBriefs(List.of(question.getAuthorId())).get(question.getAuthorId());
        return new QuestionDetailResponse(
                question.getId(),
                question.getTitle(),
                question.getSummary(),
                toBoardBrief(board, question.getBoardId()),
                toTagBriefs(tags),
                toAuthor(author, question.getAuthorId()),
                question.getAnswerCount(),
                question.getCommentCount() == null ? 0 : question.getCommentCount(),
                question.getViewCount(),
                isSolved(question),
                question.getAcceptedAnswerId(),
                question.getContentMd(),
                question.getCreatedAt(),
                question.getUpdatedAt(),
                question.getLastEditedAt(),
                isPinned(question),
                isFeatured(question),
                isLocked(question),
                question.getStatus(),
                question.getReviewNote());
    }

    /** 批量组装列表项：作者 / 板块 / 标签各查一次（禁止 N+1） */
    private List<QuestionListItemResponse> assembleListItems(List<Question> questions) {
        if (questions.isEmpty()) {
            return List.of();
        }
        List<Long> authorIds = questions.stream().map(Question::getAuthorId).distinct().toList();
        List<Long> boardIds = questions.stream().map(Question::getBoardId).distinct().toList();
        List<Long> questionIds = questions.stream().map(Question::getId).toList();

        Map<Long, UserBrief> authors = userService.findBriefs(authorIds);
        Map<Long, BoardRef> boards = boardService.findRefsByIds(boardIds);
        Map<Long, List<TagRef>> tagsByQuestion = loadTagsByQuestionIds(questionIds);

        return questions.stream()
                .map(question -> new QuestionListItemResponse(
                        question.getId(),
                        question.getTitle(),
                        question.getSummary(),
                        toBoardBrief(boards.get(question.getBoardId()), question.getBoardId()),
                        toTagBriefs(tagsByQuestion.getOrDefault(question.getId(), List.of())),
                        toAuthor(authors.get(question.getAuthorId()), question.getAuthorId()),
                        question.getAnswerCount(),
                        question.getViewCount(),
                        isSolved(question),
                        question.getAcceptedAnswerId(),
                        question.getCreatedAt(),
                        isPinned(question),
                        isFeatured(question),
                        isLocked(question),
                        question.getStatus()))
                .toList();
    }

    /** 批量取多问题标签，按关联插入顺序分组返回 */
    private Map<Long, List<TagRef>> loadTagsByQuestionIds(List<Long> questionIds) {
        List<QuestionTag> relations = questionTagMapper.selectList(new LambdaQueryWrapper<QuestionTag>()
                .in(QuestionTag::getQuestionId, questionIds)
                .orderByAsc(QuestionTag::getId));
        if (relations.isEmpty()) {
            return Map.of();
        }
        List<Long> tagIds = relations.stream().map(QuestionTag::getTagId).distinct().toList();
        Map<Long, TagRef> tagMap = tagService.findRefsByIds(tagIds);
        return relations.stream()
                .filter(relation -> tagMap.containsKey(relation.getTagId()))
                .collect(Collectors.groupingBy(QuestionTag::getQuestionId,
                        // 注意不能写 tagMap::get：那会把整个 QuestionTag 当 key 传入
                        Collectors.mapping(relation -> tagMap.get(relation.getTagId()), Collectors.toList())));
    }

    private static boolean isSolved(Question question) {
        return question.getAcceptedAnswerId() != null;
    }

    private List<PostListItemResponse.TagBrief> toTagBriefs(List<TagRef> tags) {
        return tags.stream()
                .map(tag -> new PostListItemResponse.TagBrief(tag.id(), tag.name()))
                .toList();
    }

    private PostListItemResponse.BoardBrief toBoardBrief(BoardRef board, Long fallbackId) {
        return board == null
                ? new PostListItemResponse.BoardBrief(fallbackId, null, null)
                : new PostListItemResponse.BoardBrief(board.id(), board.slug(), board.name());
    }

    private PostAuthorResponse toAuthor(UserBrief brief, Long fallbackId) {
        return brief == null
                ? new PostAuthorResponse(fallbackId, null, null, null, null)
                : new PostAuthorResponse(brief.id(), brief.username(), brief.nickname(), brief.avatarUrl(), brief.role());
    }
}
