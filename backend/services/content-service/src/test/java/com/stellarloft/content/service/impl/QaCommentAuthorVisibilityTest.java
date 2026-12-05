package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.AnswerComment;
import com.stellarloft.content.entity.QuestionComment;
import com.stellarloft.content.map.AnswerCommentMapper;
import com.stellarloft.content.map.AnswerCommentVoteMapper;
import com.stellarloft.content.map.QuestionCommentMapper;
import com.stellarloft.content.map.QuestionCommentVoteMapper;
import com.stellarloft.content.service.AnswerService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.AnswerRef;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回答评论 / 问题评论列表的作者可见性回归测试。
 *
 * <p>与帖子评论同口径：被封禁/停用作者的评论不得出现在他人视角，作者本人例外。
 */
class QaCommentAuthorVisibilityTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AnswerComment.class);
        TableInfoHelper.initTableInfo(assistant, QuestionComment.class);
    }

    @Test
    void answerCommentPageFiltersRestrictedAuthorsAndBindsViewerId() {
        AnswerCommentMapper mapper = mock(AnswerCommentMapper.class);
        AnswerService answerService = mock(AnswerService.class);
        QuestionService questionService = mock(QuestionService.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(answerService.publishedRef(31L)).thenReturn(new AnswerRef(31L, 21L, 1L, "summary", "PUBLISHED"));
        List<Wrapper<AnswerComment>> executed = capturePage(mapper);
        AnswerCommentServiceImpl service = new AnswerCommentServiceImpl(mapper, answerService,
                questionService, userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(AnswerCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class),
                mock(ContentBlockGuard.class));

        service.pageRootComments(31L, 1, 10, "newest", 7L);

        assertAuthorClause(executed.get(0), 7L);
    }

    @Test
    void questionCommentPageFiltersRestrictedAuthorsAndBindsViewerId() {
        QuestionCommentMapper mapper = mock(QuestionCommentMapper.class);
        QuestionService questionService = mock(QuestionService.class);
        UserFacade userFacade = mock(UserFacade.class);
        List<Wrapper<QuestionComment>> executed = capturePage(mapper);
        QuestionCommentServiceImpl service = new QuestionCommentServiceImpl(mapper, questionService,
                userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(QuestionCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class),
                mock(ContentBlockGuard.class));

        service.pageRootComments(21L, 1, 10, "newest", 7L);

        assertAuthorClause(executed.get(0), 7L);
    }

    @Test
    void anonymousQaCommentPageAppliesClauseWithoutSelfException() {
        QuestionCommentMapper mapper = mock(QuestionCommentMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        List<Wrapper<QuestionComment>> executed = capturePage(mapper);
        QuestionCommentServiceImpl service = new QuestionCommentServiceImpl(mapper,
                mock(QuestionService.class), userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(QuestionCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class),
                mock(ContentBlockGuard.class));

        service.pageRootComments(21L, 1, 10, "newest", null);

        String sql = executed.get(0).getSqlSegment();
        assertThat(sql).contains("NOT EXISTS (SELECT 1 FROM t_content_user_projection u WHERE u.user_id = author_id");
        assertThat(sql).doesNotContain("OR author_id =");
        verify(userFacade, never()).listBlockedRelationIds(any());
    }

    @Test
    void answerCommentPageExcludesBlockedAuthors() {
        AnswerCommentMapper mapper = mock(AnswerCommentMapper.class);
        AnswerService answerService = mock(AnswerService.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(answerService.publishedRef(31L)).thenReturn(new AnswerRef(31L, 21L, 1L, "summary", "PUBLISHED"));
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(99L));
        List<Wrapper<AnswerComment>> executed = capturePage(mapper);
        AnswerCommentServiceImpl service = new AnswerCommentServiceImpl(mapper, answerService,
                mock(QuestionService.class), userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(AnswerCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class), mock(ContentBlockGuard.class));

        service.pageRootComments(31L, 1, 10, "newest", 7L);

        assertBlockedClause(executed.get(0), 99L);
    }

    @Test
    void questionCommentPageExcludesBlockedAuthors() {
        QuestionCommentMapper mapper = mock(QuestionCommentMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(99L));
        List<Wrapper<QuestionComment>> executed = capturePage(mapper);
        QuestionCommentServiceImpl service = new QuestionCommentServiceImpl(mapper,
                mock(QuestionService.class), userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(QuestionCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class), mock(ContentBlockGuard.class));

        service.pageRootComments(21L, 1, 10, "newest", 7L);

        assertBlockedClause(executed.get(0), 99L);
    }

    @Test
    void questionCommentPreviewRepliesExcludeBlockedAuthorsAndReplyCountUsesFilteredRows() {
        QuestionCommentMapper mapper = mock(QuestionCommentMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(99L));

        QuestionComment root = new QuestionComment();
        root.setId(100L);
        root.setQuestionId(21L);
        root.setAuthorId(3L);
        root.setContent("root");
        QuestionComment visibleReply = new QuestionComment();
        visibleReply.setId(200L);
        visibleReply.setRootId(100L);
        visibleReply.setQuestionId(21L);
        visibleReply.setAuthorId(4L);
        visibleReply.setContent("visible");
        when(mapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<QuestionComment> page = inv.getArgument(0);
            page.setRecords(List.of(root));
            return page;
        });
        when(mapper.selectList(any())).thenReturn(List.of(visibleReply));

        QuestionCommentServiceImpl service = new QuestionCommentServiceImpl(mapper,
                mock(QuestionService.class), userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(QuestionCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class), mock(ContentBlockGuard.class));

        var page = service.pageRootComments(21L, 1, 10, "newest", 7L);

        ArgumentCaptor<Wrapper<QuestionComment>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper, atLeastOnce()).selectList(captor.capture());
        assertBlockedClause(captor.getValue(), 99L);
        assertThat(page.list()).hasSize(1);
        assertThat(page.list().get(0).replyCount()).isEqualTo(1);
        assertThat(page.list().get(0).replies()).extracting(comment -> comment.id()).containsExactly(200L);
    }

    @Test
    void answerReplyPageReturnsEmptyWhenRootAuthorIsBlocked() {
        AnswerCommentMapper mapper = mock(AnswerCommentMapper.class);
        AnswerService answerService = mock(AnswerService.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(99L));
        when(answerService.publishedRef(31L)).thenReturn(new AnswerRef(31L, 21L, 1L, "summary", "PUBLISHED"));
        AnswerComment root = new AnswerComment();
        root.setId(100L);
        root.setAnswerId(31L);
        root.setAuthorId(99L);
        when(mapper.selectById(100L)).thenReturn(root);
        AnswerCommentServiceImpl service = new AnswerCommentServiceImpl(mapper, answerService,
                mock(QuestionService.class), userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(AnswerCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class), mock(ContentBlockGuard.class));

        var page = service.pageReplies(100L, 1, 10, 7L);

        assertThat(page.list()).isEmpty();
        assertThat(page.total()).isZero();
        verify(mapper, never()).selectPage(any(), any());
    }

    @Test
    void questionReplyPageReturnsEmptyWhenRootAuthorIsBlocked() {
        QuestionCommentMapper mapper = mock(QuestionCommentMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(99L));
        QuestionComment root = new QuestionComment();
        root.setId(100L);
        root.setQuestionId(21L);
        root.setAuthorId(99L);
        when(mapper.selectById(100L)).thenReturn(root);
        QuestionCommentServiceImpl service = new QuestionCommentServiceImpl(mapper,
                mock(QuestionService.class), userFacade, mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(QuestionCommentVoteMapper.class),
                new TransactionTemplate(transactionManager()), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class), mock(ContentBlockGuard.class));

        var page = service.pageReplies(100L, 1, 10, 7L);

        assertThat(page.list()).isEmpty();
        assertThat(page.total()).isZero();
        verify(mapper, never()).selectPage(any(), any());
    }

    private static <T> List<Wrapper<T>> capturePage(com.baomidou.mybatisplus.core.mapper.BaseMapper<T> mapper) {
        List<Wrapper<T>> executed = new ArrayList<>();
        when(mapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<T> page = inv.getArgument(0);
            executed.add(inv.getArgument(1));
            page.setRecords(List.of());
            return page;
        });
        return executed;
    }

    private static void assertAuthorClause(Wrapper<?> wrapper, long viewerId) {
        String sql = wrapper.getSqlSegment();
        assertThat(sql).contains("NOT EXISTS (SELECT 1 FROM t_content_user_projection u WHERE u.user_id = author_id")
                .contains("'BANNED','DISABLED'")
                .containsPattern("OR author_id = #\\{ew\\.paramNameValuePairs\\.MPGENVAL\\d+}");
        if (wrapper instanceof AbstractWrapper<?, ?, ?> abstractWrapper) {
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) abstractWrapper.getParamNameValuePairs();
            assertThat(params).containsValue(viewerId);
        } else {
            throw new AssertionError("expected an AbstractWrapper, got " + wrapper.getClass());
        }
    }

    private static void assertBlockedClause(Wrapper<?> wrapper, long blockedId) {
        assertThat(wrapper.getSqlSegment()).contains("author_id NOT IN");
        if (wrapper instanceof AbstractWrapper<?, ?, ?> abstractWrapper) {
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) abstractWrapper.getParamNameValuePairs();
            assertThat(params).containsValue(blockedId);
        } else {
            throw new AssertionError("expected an AbstractWrapper, got " + wrapper.getClass());
        }
    }

    private static PlatformTransactionManager transactionManager() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return manager;
    }
}
