package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.query.QuestionListQuery;
import com.stellarloft.content.entity.Post;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.map.AnswerMapper;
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
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.QuestionListItemResponse;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 「只看我关注的标签」列表过滤（V52）。
 *
 * <p>重点在三件容易出错的事：
 * <ol>
 *   <li><b>登录与互斥</b>：{@code followingTags=true} 未登录 → 401；与 {@code following=true} 同传 → 400；</li>
 *   <li><b>空关注不查库</b>：关注了 0 个启用标签时直接空页，连身份服务的拉黑查询都不发；</li>
 *   <li><b>标签 ID 走预编译参数</b>：SQL 里只出现 {@code {0}..{n}} 占位符，绝不把 ID 拼进 {@code IN}。</li>
 * </ol>
 */
class FollowingTagsFeedTest {

    private static final long VIEWER = 7L;

    private PostMapper postMapper;
    private PostServiceImpl postService;
    private QuestionMapper questionMapper;
    private QuestionServiceImpl questionService;
    private TagFollowService tagFollowService;
    private UserFacade userFacade;

    /**
     * 列表查询里有 {@code wrapper.select(Post.class, ...)}（排除正文大字段），它依赖 MyBatis-Plus 的
     * {@code TableInfo} 已注册；纯 Mockito 测试没有容器，必须显式初始化，否则 NPE。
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
        questionMapper = mock(QuestionMapper.class);
        tagFollowService = mock(TagFollowService.class);
        userFacade = mock(UserFacade.class);

        postService = new PostServiceImpl(postMapper, mock(PostTagMapper.class), mock(BoardService.class),
                mock(TagService.class), tagFollowService, userFacade, mock(PostViewService.class),
                mock(SensitiveContentGuard.class), mock(ReviewPolicy.class), mock(MentionService.class),
                mock(ApplicationEventPublisher.class), mock(TransactionTemplate.class),
                mock(ContentQuotaService.class), mock(ContentCascadeDeleteService.class));
        questionService = new QuestionServiceImpl(questionMapper, mock(QuestionTagMapper.class),
                mock(AnswerMapper.class), mock(BoardService.class), mock(TagService.class), tagFollowService,
                userFacade, mock(QuestionViewService.class), mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class), mock(MentionService.class), mock(ApplicationEventPublisher.class),
                mock(TransactionTemplate.class), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));
    }

    // ===== 登录与互斥 =====

    @Test
    void postFeedRequiresLogin() {
        assertThatThrownBy(() -> postService.pagePublished(1, 10, null, null, null, null, "latest", false, true, null))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));
        verifyNoInteractions(postMapper, tagFollowService);
    }

    @Test
    void questionFeedRequiresLogin() {
        assertThatThrownBy(() -> questionService.pagePublished(query(true, null)))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));
        verifyNoInteractions(questionMapper, tagFollowService);
    }

    @Test
    void postFeedRejectsCombiningFollowingWithFollowingTags() {
        assertThatThrownBy(() -> postService.pagePublished(1, 10, null, null, null, null, "latest", true, true, VIEWER))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("不能同时为 true")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(postMapper, tagFollowService);
    }

    @Test
    void questionFeedRejectsCombiningFollowingWithFollowingTags() {
        assertThatThrownBy(() -> questionService.pagePublished(
                new QuestionListQuery(1, 10, null, null, null, null, "latest", null, null, true, true, VIEWER)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("不能同时为 true");
        verifyNoInteractions(questionMapper, tagFollowService);
    }

    // ===== 空关注短路 =====

    @Test
    void postFeedWithNoFollowedTagsReturnsEmptyPageWithoutQuerying() {
        when(tagFollowService.followingActiveTagIds(VIEWER)).thenReturn(List.of());

        PageResult<PostListItemResponse> page =
                postService.pagePublished(1, 10, null, null, null, null, "latest", false, true, VIEWER);

        assertThat(page.list()).isEmpty();
        assertThat(page.total()).isZero();
        verify(postMapper, never()).selectPage(any(), any());
        // 连身份服务的拉黑查询都不该发
        verifyNoInteractions(userFacade);
    }

    @Test
    void questionFeedWithNoFollowedTagsReturnsEmptyPageWithoutQuerying() {
        when(tagFollowService.followingActiveTagIds(VIEWER)).thenReturn(List.of());

        PageResult<QuestionListItemResponse> page = questionService.pagePublished(query(true, VIEWER));

        assertThat(page.list()).isEmpty();
        verify(questionMapper, never()).selectPage(any(), any());
        verifyNoInteractions(userFacade);
    }

    // ===== SQL 片段 =====

    @Test
    void postFeedFilterIsParameterizedAndUsesThePostRelationTable() {
        stubPostQuery();
        when(tagFollowService.followingActiveTagIds(VIEWER)).thenReturn(List.of(1L, 4L));

        postService.pagePublished(1, 10, null, null, null, null, "latest", false, true, VIEWER);

        Wrapper<Post> wrapper = capturePostWrapper();
        String sql = wrapper.getSqlSegment();
        assertThat(sql).contains("EXISTS (SELECT 1 FROM t_post_tag ft WHERE ft.post_id = t_post.id AND ft.tag_id IN (");
        // 占位符必须已被 MyBatis-Plus 换成预编译参数，不能残留 {0}
        assertThat(sql).doesNotContain("{0}", "{1}");
        assertThat(paramValues(wrapper)).containsValue(1L).containsValue(4L);
    }

    @Test
    void questionFeedFilterIsParameterizedAndUsesTheQuestionRelationTable() {
        stubQuestionQuery();
        when(tagFollowService.followingActiveTagIds(VIEWER)).thenReturn(List.of(1L, 4L));

        questionService.pagePublished(query(true, VIEWER));

        Wrapper<Question> wrapper = captureQuestionWrapper();
        String sql = wrapper.getSqlSegment();
        assertThat(sql).contains("EXISTS (SELECT 1 FROM t_question_tag ft WHERE ft.question_id = t_question.id"
                + " AND ft.tag_id IN (");
        assertThat(sql).doesNotContain("{0}", "{1}");
        assertThat(paramValues(wrapper)).containsValue(1L).containsValue(4L);
    }

    @Test
    void postFeedStillAppliesVisibilityAndBoardFiltersAlongsideTagFilter() {
        stubPostQuery();
        when(tagFollowService.followingActiveTagIds(VIEWER)).thenReturn(List.of(1L));

        postService.pagePublished(1, 10, 5L, null, null, null, "latest", false, true, VIEWER);

        String sql = capturePostWrapper().getSqlSegment();
        // 四道门 + 板块过滤都不能被关注标签流挤掉
        assertThat(sql).contains("status =", "board_id =", "NOT EXISTS (SELECT 1 FROM t_content_user_projection u");
    }

    @Test
    void postFeedStillExcludesBlockedAuthors() {
        stubPostQuery();
        // 关注标签流不能绕过拉黑：被拉黑作者的内容即使命中标签也不该出现
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of(99L));
        when(tagFollowService.followingActiveTagIds(VIEWER)).thenReturn(List.of(1L));

        postService.pagePublished(1, 10, null, null, null, null, "latest", false, true, VIEWER);

        Wrapper<Post> wrapper = capturePostWrapper();
        assertThat(wrapper.getSqlSegment()).contains("author_id NOT IN");
        assertThat(paramValues(wrapper)).containsValue(99L);
    }

    // ===== 夹具 =====

    private static QuestionListQuery query(boolean followingTags, Long viewerId) {
        return new QuestionListQuery(1, 10, null, null, null, null, "latest",
                null, null, false, followingTags, viewerId);
    }

    private void stubPostQuery() {
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of());
        when(postMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Post> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
    }

    private void stubQuestionQuery() {
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of());
        when(questionMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Question> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
    }

    @SuppressWarnings("unchecked")
    private Wrapper<Post> capturePostWrapper() {
        ArgumentCaptor<Wrapper<Post>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(postMapper).selectPage(any(), captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private Wrapper<Question> captureQuestionWrapper() {
        ArgumentCaptor<Wrapper<Question>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(questionMapper).selectPage(any(), captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> paramValues(Wrapper<?> wrapper) {
        return (Map<String, Object>) ((AbstractWrapper<?, ?, ?>) wrapper).getParamNameValuePairs();
    }
}
