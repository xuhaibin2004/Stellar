package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.PostCreateRequest;
import com.stellarloft.content.dto.PostUpdateRequest;
import com.stellarloft.content.dto.QuestionCreateRequest;
import com.stellarloft.content.dto.QuestionUpdateRequest;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Post;
import com.stellarloft.content.entity.PostTag;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.entity.QuestionTag;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionTagMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.PostViewService;
import com.stellarloft.content.service.QuestionViewService;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.vo.BoardRef;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PostQuestionPublicationGateTest {

    private PostMapper postMapper;
    private PostTagMapper postTagMapper;
    private QuestionMapper questionMapper;
    private QuestionTagMapper questionTagMapper;
    private BoardService boardService;
    private UserFacade userFacade;
    private TagService tagService;
    private PostServiceImpl postService;
    private QuestionServiceImpl questionService;

    /**
     * 驳回分支会走 {@code new LambdaUpdateWrapper<Post>().set(Post::getReviewNote, null)}，
     * 纯 Mockito 环境没有 MyBatis-Plus 启动时的 TableInfo 注册，必须先手工初始化，
     * 否则报「can not find lambda cache for this entity」。
     */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Post.class);
        TableInfoHelper.initTableInfo(assistant, Question.class);
    }

    @BeforeEach
    void setUp() {
        postMapper = mock(PostMapper.class);
        postTagMapper = mock(PostTagMapper.class);
        questionMapper = mock(QuestionMapper.class);
        questionTagMapper = mock(QuestionTagMapper.class);
        boardService = mock(BoardService.class);
        userFacade = mock(UserFacade.class);
        tagService = mock(TagService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        TransactionTemplate transactionTemplate = new TransactionTemplate(txManager);
        Board active = board(5L, true);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(active);
        when(boardService.requireActiveById(5L)).thenReturn(active);
        when(boardService.requireActiveRef(5L)).thenReturn(new BoardRef(5L, "backend", "Backend", 1));
        when(userFacade.requireActiveUser(anyLong())).thenReturn(brief(10L));
        when(userFacade.levelOf(anyLong())).thenReturn(ReputationLevel.L1);
        when(userFacade.authorSnapshot(anyLong())).thenReturn(new AuthorSnapshot("USER", 30, 10));
        when(userFacade.findBriefs(any())).thenReturn(Map.of(10L, brief(10L)));
        Tag tag = new Tag();
        tag.setId(3L);
        tag.setName("Java");
        PostTag relation = new PostTag();
        relation.setId(1L);
        relation.setPostId(1L);
        relation.setTagId(3L);
        when(postTagMapper.selectList(any())).thenReturn(List.of(relation));
        when(tagService.findByIds(any())).thenReturn(Map.of(3L, tag));

        postService = new PostServiceImpl(postMapper, postTagMapper, boardService, tagService,
                mock(TagFollowService.class), userFacade,
                mock(PostViewService.class), mock(SensitiveContentGuard.class), mock(ReviewPolicy.class),
                mock(MentionService.class), mock(ApplicationEventPublisher.class), transactionTemplate,
                mock(ContentQuotaService.class), mock(ContentCascadeDeleteService.class));
        questionService = new QuestionServiceImpl(questionMapper, questionTagMapper, mock(com.stellarloft.content.map.AnswerMapper.class),
                boardService, tagService, mock(TagFollowService.class), userFacade,
                mock(QuestionViewService.class),
                mock(SensitiveContentGuard.class), mock(ReviewPolicy.class), mock(MentionService.class),
                mock(ApplicationEventPublisher.class), transactionTemplate, mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));
    }

    @Test
    void postCreateRechecksDisabledBoardInsideTransaction() {
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board(5L, false));

        assertBlocked(() -> postService.create(10L, publishRequest()), ErrorCode.STATE_NOT_ALLOWED);

        verify(postMapper, never()).insert(any(Post.class));
        verify(boardService).requireByIdForUpdate(5L);
    }

    @Test
    void questionCreateRechecksDisabledBoardInsideTransaction() {
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board(5L, false));

        assertBlocked(() -> questionService.create(10L, questionRequest()), ErrorCode.STATE_NOT_ALLOWED);

        verify(questionMapper, never()).insert(any(Question.class));
        verify(boardService).requireByIdForUpdate(5L);
    }

    @Test
    void postPublishLocksBoardBeforeContentAndRejectsDisabledBoard() {
        Post post = post(1L, 10L, 5L, Post.STATUS_DRAFT);
        when(postMapper.selectById(1L)).thenReturn(post);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(post);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board(5L, false));

        assertBlocked(() -> postService.publish(1L, 10L), ErrorCode.STATE_NOT_ALLOWED);

        InOrder order = inOrder(boardService, postMapper);
        order.verify(boardService).requireByIdForUpdate(5L);
        order.verify(postMapper).selectByIdForUpdate(1L);
        verify(postMapper, never()).updateById(any(Post.class));
    }

    @Test
    void questionApproveLocksBoardBeforeContentAndRejectsDisabledBoard() {
        Question question = question(1L, 10L, 5L, Question.STATUS_PENDING);
        when(questionMapper.selectById(1L)).thenReturn(question);
        when(questionMapper.selectByIdForUpdate(1L)).thenReturn(question);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board(5L, false));

        assertBlocked(() -> questionService.approveReview(1L), ErrorCode.STATE_NOT_ALLOWED);

        InOrder order = inOrder(boardService, questionMapper);
        order.verify(boardService).requireByIdForUpdate(5L);
        order.verify(questionMapper).selectByIdForUpdate(1L);
        verify(questionMapper, never()).update(any(), any());
    }

    @Test
    void rejectionStillWorksWhenBoardIsDisabled() {
        Post post = post(1L, 10L, 5L, Post.STATUS_PENDING);
        Question question = question(2L, 10L, 5L, Question.STATUS_PENDING);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board(5L, false));
        when(postMapper.selectById(1L)).thenReturn(post);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(post);
        when(questionMapper.selectById(2L)).thenReturn(question);
        when(questionMapper.selectByIdForUpdate(2L)).thenReturn(question);

        postService.rejectReview(1L, "不符合规范");
        questionService.rejectReview(2L, "不符合规范");

        assertThat(post.getStatus()).isEqualTo(Post.STATUS_REJECTED);
        assertThat(question.getStatus()).isEqualTo(Question.STATUS_REJECTED);
        verify(postMapper).updateById(post);
        verify(questionMapper).updateById(question);
    }

    @Test
    void hiddenContentCannotBeRestoredIntoDisabledBoard() {
        Post post = post(1L, 10L, 5L, Post.STATUS_HIDDEN);
        Question question = question(2L, 10L, 5L, Question.STATUS_HIDDEN);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board(5L, false));
        when(postMapper.selectById(1L)).thenReturn(post);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(post);
        when(questionMapper.selectById(2L)).thenReturn(question);
        when(questionMapper.selectByIdForUpdate(2L)).thenReturn(question);

        assertBlocked(() -> postService.setHidden(1L, false), ErrorCode.STATE_NOT_ALLOWED);
        assertBlocked(() -> questionService.setHidden(2L, false), ErrorCode.STATE_NOT_ALLOWED);

        verify(postMapper, never()).update(any(), any());
        verify(questionMapper, never()).update(any(), any());
    }

    @Test
    void publishRechecksAuthorAfterTransactionalLocks() {
        Post post = post(1L, 10L, 5L, Post.STATUS_DRAFT);
        when(postMapper.selectById(1L)).thenReturn(post);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(post);
        when(userFacade.requireActiveUser(10L)).thenReturn(brief(10L))
                .thenThrow(new BizException(ErrorCode.ACCOUNT_DISABLED));

        assertBlocked(() -> postService.publish(1L, 10L), ErrorCode.ACCOUNT_DISABLED);

        verify(userFacade, org.mockito.Mockito.times(2)).requireActiveUser(10L);
        verify(postMapper, never()).updateById(any(Post.class));
    }

    @Test
    void approvalRechecksAuthorInsideTransaction() {
        Question question = question(1L, 10L, 5L, Question.STATUS_PENDING);
        when(questionMapper.selectById(1L)).thenReturn(question);
        when(questionMapper.selectByIdForUpdate(1L)).thenReturn(question);
        when(userFacade.requireActiveUser(10L)).thenThrow(new BizException(ErrorCode.ACCOUNT_DISABLED));

        assertBlocked(() -> questionService.approveReview(1L), ErrorCode.ACCOUNT_DISABLED);

        verify(userFacade).requireActiveUser(10L);
        verify(questionMapper, never()).update(any(), any());
    }

    @Test
    void publishedPostRemainsReadableAndEditableInDisabledBoard() {
        Board disabled = board(5L, false);
        Post post = post(1L, 10L, 5L, Post.STATUS_PUBLISHED);
        post.setTitle("Published title");
        post.setContentMd("body");
        post.setViewCount(0);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(disabled);
        when(boardService.findByIds(any())).thenReturn(Map.of(5L, disabled));
        when(postMapper.selectVisibleById(1L, null)).thenReturn(post);
        when(postMapper.selectById(1L)).thenReturn(post);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(post);

        assertThat(postService.getDetail(1L, null, null).id()).isEqualTo(1L);
        postService.update(1L, 10L, new PostUpdateRequest("Published title", "edited body", 5L,
                List.of("Java"), true));

        verify(postMapper).updateById(post);
        verify(boardService, never()).requireActiveById(anyLong());
    }

    @Test
    void publishedQuestionRemainsReadableAndEditableInDisabledBoard() {
        Board disabled = board(5L, false);
        Question question = question(1L, 10L, 5L, Question.STATUS_PUBLISHED);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(disabled);
        when(boardService.findRefsByIds(any())).thenReturn(Map.of(5L, new BoardRef(5L, "backend", "Backend", 0)));
        when(questionMapper.selectVisibleById(1L, null)).thenReturn(question);
        when(questionMapper.selectById(1L)).thenReturn(question);
        when(questionMapper.selectByIdForUpdate(1L)).thenReturn(question);

        assertThat(questionService.getDetail(1L, null, null).id()).isEqualTo(1L);
        questionService.update(1L, 10L, new QuestionUpdateRequest("Question title", "edited body", 5L,
                List.of("Java")));

        verify(questionMapper).updateById(question);
        verify(boardService, never()).requireActiveRef(anyLong());
    }

    // ===== retainableTagIds：发布门强校验 vs 编辑保留（I4 / 设计文档 5.4） =====

    @Test
    void postRejectedResubmitValidatesTagsAsNewContent() {
        Post post = post(1L, 10L, 5L, Post.STATUS_REJECTED);
        stubPostUpdate(post);

        postService.update(1L, 10L, new PostUpdateRequest("Post title", "body", 5L, List.of("Java"), true));

        // 驳回重提是一次新的发布动作：必须传空集合，停用标签会在 findOrCreateByNames 里被拒（I4）
        verify(tagService).findOrCreateByNames(List.of("Java"), Set.of());
    }

    @Test
    void postDraftPublishValidatesTagsAsNewContent() {
        Post post = post(1L, 10L, 5L, Post.STATUS_DRAFT);
        stubPostUpdate(post);

        postService.update(1L, 10L, new PostUpdateRequest("Post title", "body", 5L, List.of("Java"), true));

        // 草稿发布同理：否则可以先把标签挂到草稿上，等管理员停用后再发布
        verify(tagService).findOrCreateByNames(List.of("Java"), Set.of());
    }

    @Test
    void postDraftSaveKeepsExistingTags() {
        Post post = post(1L, 10L, 5L, Post.STATUS_DRAFT);
        stubPostUpdate(post);

        postService.update(1L, 10L, new PostUpdateRequest("Post title", "body", 5L, List.of("Java"), false));

        // 草稿保存不发布：允许保留原有的已停用标签
        verify(tagService).findOrCreateByNames(List.of("Java"), Set.of(3L));
    }

    @Test
    void publishedPostEditKeepsExistingTags() {
        Post post = post(1L, 10L, 5L, Post.STATUS_PUBLISHED);
        stubPostUpdate(post);

        postService.update(1L, 10L, new PostUpdateRequest("Post title", "body", 5L, List.of("Java"), true));

        // 已发布编辑：保留集合取自替换前的关联，停用标签不会被误判成新选标签
        verify(tagService).findOrCreateByNames(List.of("Java"), Set.of(3L));
    }

    @Test
    void questionRejectedResubmitValidatesTagsAsNewContent() {
        Question question = question(1L, 10L, 5L, Question.STATUS_REJECTED);
        stubQuestionUpdate(question);

        questionService.update(1L, 10L, new QuestionUpdateRequest("Question title", "body", 5L,
                List.of("Java")));

        verify(tagService).findOrCreateRefs(List.of("Java"), Set.of());
    }

    @Test
    void publishedQuestionEditKeepsExistingTags() {
        Question question = question(1L, 10L, 5L, Question.STATUS_PUBLISHED);
        stubQuestionUpdate(question);

        questionService.update(1L, 10L, new QuestionUpdateRequest("Question title", "body", 5L,
                List.of("Java")));

        verify(tagService).findOrCreateRefs(List.of("Java"), Set.of(3L));
    }

    /** 帖子 update 的公共桩：取行 / 锁行 / 板块 / 标签解析 / 详情组装 */
    private void stubPostUpdate(Post post) {
        Tag java = new Tag();
        java.setId(3L);
        java.setName("Java");
        when(postMapper.selectById(1L)).thenReturn(post);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(post);
        when(boardService.findByIds(any())).thenReturn(Map.of(5L, board(5L, true)));
        when(tagService.findOrCreateByNames(any(), any())).thenReturn(List.of(java));
    }

    /** 问题 update 的公共桩：取行 / 锁行 / 板块 / 现有标签关联 / 标签解析 / 详情组装 */
    private void stubQuestionUpdate(Question question) {
        QuestionTag relation = new QuestionTag();
        relation.setId(1L);
        relation.setQuestionId(1L);
        relation.setTagId(3L);
        TagRef java = new TagRef(3L, "Java");
        when(questionMapper.selectById(1L)).thenReturn(question);
        when(questionMapper.selectByIdForUpdate(1L)).thenReturn(question);
        when(questionTagMapper.selectList(any())).thenReturn(List.of(relation));
        when(tagService.findRefsByIds(any())).thenReturn(Map.of(3L, java));
        when(tagService.findOrCreateRefs(any(), any())).thenReturn(List.of(java));
        when(boardService.findRefsByIds(any())).thenReturn(Map.of(5L, new BoardRef(5L, "backend", "Backend", 1)));
    }

    private static PostCreateRequest publishRequest() {
        return new PostCreateRequest("Post title", "body", 5L, List.of("Java"), true);
    }

    private static QuestionCreateRequest questionRequest() {
        return new QuestionCreateRequest("Question title", "body", 5L, List.of("Java"));
    }

    private static Post post(Long id, Long authorId, Long boardId, String status) {
        Post post = new Post();
        post.setId(id);
        post.setAuthorId(authorId);
        post.setBoardId(boardId);
        post.setStatus(status);
        post.setTitle("Post title");
        post.setContentMd("body");
        return post;
    }

    private static Question question(Long id, Long authorId, Long boardId, String status) {
        Question question = new Question();
        question.setId(id);
        question.setAuthorId(authorId);
        question.setBoardId(boardId);
        question.setStatus(status);
        question.setTitle("Question title");
        question.setContentMd("body");
        return question;
    }

    private static Board board(Long id, boolean active) {
        Board board = new Board();
        board.setId(id);
        board.setIsActive(active ? 1 : 0);
        return board;
    }

    private static UserBrief brief(Long id) {
        return new UserBrief(id, "u" + id, "U" + id, null, "USER");
    }

    private static void assertBlocked(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode()).isEqualTo(expected));
    }
}
