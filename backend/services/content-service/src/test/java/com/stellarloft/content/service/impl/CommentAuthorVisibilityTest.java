package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Comment;
import com.stellarloft.content.map.CommentMapper;
import com.stellarloft.content.map.CommentVoteMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.PostRef;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 评论列表的「作者可见性」回归测试。
 *
 * <p>评论表没有作者状态列，被封禁/停用作者的评论必须由 SQL 条件排除（本人例外），
 * 否则封禁用户的历史评论在帖子/问题/回答评论区仍然可见。三个评论域共用同一条件。
 */
class CommentAuthorVisibilityTest {

    private final List<Wrapper<Comment>> executed = new ArrayList<>();
    private List<Comment> pageRecords = List.of();
    private CommentMapper commentMapper;
    private PostService postService;
    private CommentServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper 解析 Comment::getXxx 需要 MyBatis-Plus 的实体元数据缓存
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Comment.class);
    }

    @BeforeEach
    void setUp() {
        commentMapper = mock(CommentMapper.class);
        postService = mock(PostService.class);
        when(postService.requirePublishedRef(1L)).thenReturn(new PostRef(1L, 2L, "t", false));
        when(commentMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Comment> page = inv.getArgument(0);
            executed.add(inv.getArgument(1));
            page.setRecords(pageRecords);
            return page;
        });
        when(commentMapper.selectList(any())).thenAnswer(inv -> {
            executed.add(inv.getArgument(0));
            return List.of();
        });
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new CommentServiceImpl(commentMapper, postService, mock(UserFacade.class),
                mock(CommentRateLimiter.class), mock(ApplicationEventPublisher.class),
                mock(SensitiveContentGuard.class), mock(MentionService.class),
                mock(CommentVoteMapper.class), new TransactionTemplate(txManager),
                mock(ContentQuotaService.class), mock(ContentCascadeDeleteService.class),
                mock(ContentBlockGuard.class));
    }

    @Test
    void rootCommentPageFiltersRestrictedAuthorsAndBindsViewerId() {
        service.pageRootComments(1L, 1, 10, "newest", 7L);

        assertThat(executed).hasSize(1);
        String sql = executed.get(0).getSqlSegment();
        assertThat(sql).contains("NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id")
                .contains("'BANNED','DISABLED'")
                .containsPattern("OR author_id = #\\{ew\\.paramNameValuePairs\\.MPGENVAL\\d+}");
        // viewerId 必须走参数绑定而不是拼进 SQL
        assertThat(params(executed.get(0))).containsValue(7L);
    }

    @Test
    void rootCommentPageForAnonymousViewerFiltersWithoutSelfException() {
        service.pageRootComments(1L, 1, 10, "newest", null);

        String sql = executed.get(0).getSqlSegment();
        assertThat(sql).contains("NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id");
        assertThat(sql).doesNotContain("OR author_id =");
    }

    @Test
    void replyPageAlsoFiltersRestrictedAuthors() {
        Comment root = new Comment();
        root.setId(100L);
        root.setPostId(1L);
        when(commentMapper.selectById(100L)).thenReturn(root);

        service.pageReplies(100L, 1, 10, 7L);

        String sql = executed.get(0).getSqlSegment();
        assertThat(sql).contains("NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id");
        assertThat(params(executed.get(0))).containsValue(7L);
    }

    @Test
    void prefetchedRepliesAreFilteredWithTheSameClause() {
        Comment root = new Comment();
        root.setId(100L);
        root.setPostId(1L);
        root.setAuthorId(3L);
        root.setContent("root");
        when(postService.requirePublishedRef(1L)).thenReturn(new PostRef(1L, 3L, "t", false));
        pageRecords = List.of(root);

        service.pageRootComments(1L, 1, 10, "newest", 7L);

        // 顶级评论分页 + 回复预取，两次查询都必须带作者条件
        ArgumentCaptor<Wrapper<Comment>> captor = captor();
        verify(commentMapper).selectPage(any(), captor.capture());
        verify(commentMapper, atLeastOnce()).selectList(captor.capture());
        assertThat(captor.getAllValues()).hasSize(2).allSatisfy(wrapper ->
                assertThat(wrapper.getSqlSegment())
                        .contains("NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id"));
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Wrapper<Comment>> captor() {
        return ArgumentCaptor.forClass(Wrapper.class);
    }

    private static Map<String, Object> params(Wrapper<Comment> wrapper) {
        if (wrapper instanceof AbstractWrapper<?, ?, ?> abstractWrapper) {
            @SuppressWarnings("unchecked")
            Map<String, Object> values = (Map<String, Object>) abstractWrapper.getParamNameValuePairs();
            return values;
        }
        throw new AssertionError("expected an AbstractWrapper, got " + wrapper.getClass());
    }
}
