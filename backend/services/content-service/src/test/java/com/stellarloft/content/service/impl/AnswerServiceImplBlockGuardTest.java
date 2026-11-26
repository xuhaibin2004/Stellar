package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.AnswerCreateRequest;
import com.stellarloft.content.dto.AnswerUpdateRequest;
import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.AnswerVoteMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回答创建 / 驳回重提 / 采纳三条写路径的拉黑拦截与校验顺序。
 *
 * <p>用真实的 {@link ContentBlockGuard} + mock 的 {@link UserFacade}：既验证守卫行为，
 * 也验证它在调用链中的位置（创建必须先于配额；采纳还必须晚于权限与可见性）。
 */
class AnswerServiceImplBlockGuardTest {

    private static final long QUESTION_ID = 200L;
    private static final long BOARD_ID = 300L;
    private static final long ANSWER_ID = 100L;
    private static final long QUESTION_AUTHOR = 20L;
    private static final long ANSWER_AUTHOR = 30L;
    private static final long ACTOR = 10L;

    private AnswerMapper answerMapper;
    private QuestionMapper questionMapper;
    private QuestionService questionService;
    private BoardService boardService;
    private UserFacade userFacade;
    private ContentQuotaService quotaService;
    private AnswerServiceImpl service;

    @BeforeEach
    void setUp() {
        answerMapper = mock(AnswerMapper.class);
        questionMapper = mock(QuestionMapper.class);
        userFacade = mock(UserFacade.class);
        quotaService = mock(ContentQuotaService.class);
        questionService = mock(QuestionService.class);
        boardService = mock(BoardService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new AnswerServiceImpl(answerMapper, questionMapper, mock(AnswerVoteMapper.class),
                questionService, boardService, userFacade, mock(ApplicationEventPublisher.class),
                mock(SensitiveContentGuard.class), mock(ReviewPolicy.class), mock(MentionService.class),
                new TransactionTemplate(txManager), quotaService, mock(ContentCascadeDeleteService.class),
                new ContentBlockGuard(userFacade));

        when(questionService.requireAnswerableRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, QUESTION_AUTHOR, "标题", false));
        when(questionService.requirePublishedRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, QUESTION_AUTHOR, "标题", false));
        when(userFacade.requireActiveUser(anyLong()))
                .thenAnswer(inv -> new UserBrief(inv.getArgument(0), "u", "U", null, "USER"));
        when(userFacade.findBriefs(any())).thenReturn(Map.of());
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
        Board board = Board.create("b", "B", "d", 0);
        board.setId(BOARD_ID);
        when(boardService.requireByIdForUpdate(BOARD_ID)).thenReturn(board);
    }

    // ===== 创建 =====

    @Test
    void createIsRejectedBeforeQuotaWhenQuestionAuthorBlockedTheAnswerer() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(QUESTION_AUTHOR, ACTOR)));

        assertThatThrownBy(() -> service.create(QUESTION_ID, ACTOR, new AnswerCreateRequest("正文")))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        // 铁律：被拦截的请求不查等级、不扣每日创作配额、不写回答行
        verify(userFacade, never()).levelOf(anyLong());
        verify(quotaService, never()).reserve(anyLong(), any(), any());
        verify(answerMapper, never()).insert(any(Answer.class));
    }

    @Test
    void createIsRejectedWhenAnswererBlockedTheQuestionAuthor() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(ACTOR, QUESTION_AUTHOR)));

        assertThatThrownBy(() -> service.create(QUESTION_ID, ACTOR, new AnswerCreateRequest("正文")))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.ACTOR_BLOCKED_MESSAGE);

        verify(answerMapper, never()).insert(any(Answer.class));
    }

    // ===== 驳回重提 =====

    @Test
    void rejectedAnswerResubmitIsRejectedBeforeTouchingTheRow() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_REJECTED, ACTOR));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(QUESTION_AUTHOR, ACTOR)));

        assertThatThrownBy(() -> service.update(ANSWER_ID, ACTOR, new AnswerUpdateRequest("新正文")))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE);

        verify(answerMapper, never()).updateById(any(Answer.class));
        verify(quotaService, never()).reserve(anyLong(), any(), any());
    }

    @Test
    void publishedAnswerEditNeverQueriesBlockRelation() {
        // 已公开回答的勘误编辑是对既有内容的修订，不是新的骚扰入口，必须放行
        Answer published = answer(Answer.STATUS_PUBLISHED, ACTOR);
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(published);
        when(answerMapper.selectByIdForUpdate(ANSWER_ID)).thenReturn(published);
        when(questionMapper.selectById(QUESTION_ID)).thenReturn(question());
        when(questionMapper.selectByIdForUpdate(QUESTION_ID)).thenReturn(question());
        when(userFacade.findBriefs(any()))
                .thenReturn(Map.of(ACTOR, new UserBrief(ACTOR, "a", "A", null, "USER")));

        assertThat(service.update(ANSWER_ID, ACTOR, new AnswerUpdateRequest("新正文"))).isNotNull();

        verify(userFacade, never()).checkBlockedPairs(any());
        verify(answerMapper).updateById(any(Answer.class));
    }

    // ===== 采纳：权限 / 可见性必须排在拉黑之前 =====

    @Test
    void acceptRejectsNonAskerWithForbiddenBeforeAnyBlockQuery() {
        // 非提问者：必须 403，绝不能先查拉黑拿到 409——否则第三方可借此探测
        // 「某回答的作者是否拉黑了我」这条跨用户隐私信息
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PUBLISHED, ANSWER_AUTHOR));

        assertThatThrownBy(() -> service.accept(ANSWER_ID, ACTOR))
                .isInstanceOf(BizException.class)
                .hasMessage("只有提问者可以采纳回答")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));

        verify(userFacade, never()).checkBlockedPairs(any());
        verify(answerMapper, never()).setAccepted(anyLong(), anyInt());
    }

    @Test
    void acceptRejectsInvisibleQuestionWithNotFoundBeforeAnyBlockQuery() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PUBLISHED, ANSWER_AUTHOR));
        when(questionService.requirePublishedRef(QUESTION_ID))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND, "问题不存在"));

        assertThatThrownBy(() -> service.accept(ANSWER_ID, ACTOR))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(userFacade, never()).checkBlockedPairs(any());
        verify(answerMapper, never()).setAccepted(anyLong(), anyInt());
    }

    @Test
    void acceptIsBlockedForLegitAskerWhenAnswerAuthorBlocked() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PUBLISHED, ANSWER_AUTHOR));
        // 合法提问者：问题作者就是操作者
        when(questionService.requirePublishedRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, ACTOR, "标题", false));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(ACTOR, ANSWER_AUTHOR)));

        assertThatThrownBy(() -> service.accept(ANSWER_ID, ACTOR))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.ACTOR_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(answerMapper, never()).setAccepted(anyLong(), anyInt());
        verify(questionMapper, never()).adjustHotScore(anyLong(), anyInt());
    }

    @Test
    void acceptReportsTargetBlockedFirstWhenAnswerAuthorBlockedTheAsker() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PUBLISHED, ANSWER_AUTHOR));
        when(questionService.requirePublishedRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, ACTOR, "标题", false));
        when(userFacade.checkBlockedPairs(any()))
                .thenReturn(Set.of(new BlockPair(ANSWER_AUTHOR, ACTOR)));

        assertThatThrownBy(() -> service.accept(ANSWER_ID, ACTOR))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE);

        verify(answerMapper, never()).setAccepted(anyLong(), anyInt());
    }

    // ===== 辅助 =====

    private static Answer answer(String status, Long authorId) {
        Answer answer = new Answer();
        answer.setId(ANSWER_ID);
        answer.setQuestionId(QUESTION_ID);
        answer.setAuthorId(authorId);
        answer.setStatus(status);
        answer.setContentMd("正文");
        return answer;
    }

    private static Question question() {
        Question question = new Question();
        question.setId(QUESTION_ID);
        question.setBoardId(BOARD_ID);
        question.setAuthorId(QUESTION_AUTHOR);
        question.setTitle("标题");
        question.setStatus(Question.STATUS_PUBLISHED);
        return question;
    }
}
