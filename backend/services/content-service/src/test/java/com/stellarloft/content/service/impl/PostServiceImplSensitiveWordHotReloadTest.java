package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.PostCreateRequest;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionTagMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.PostViewService;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 热更新端到端行为：同一个 {@link SensitiveWordMatcher} 实例被 {@code SensitiveContentGuard} 持有，
 * 动态规则一换，发帖入口的拦截结果立刻变化——<b>业务服务层零改动</b>。
 *
 * <p>这是阶段四「零入侵接入」的核心证据：{@code PostServiceImpl} 的生产代码一行没改
 * （它仍然只依赖 {@code SensitiveContentGuard}），变的只是它注入的那个内核单例。
 *
 * <p><b>哨兵的位置就是断言的位置</b>：守卫在 {@code create} 里排在
 * {@code requireActiveUser → assertCanCreateContent → levelOf → assertClean → requireActiveById} 的第 4 步，
 * 因此让第 5 步 {@code boardService.requireActiveById} 抛一个 {@code IllegalStateException}：
 * 看到这个异常 = 守卫已放行；看到 {@code BizException(10001)} = 守卫拦下了。
 * 这样断言的是「守卫之后的真实代码路径有没有被走到」，而不是「守卫自己返回了什么」。
 */
class PostServiceImplSensitiveWordHotReloadTest {

    private static final long AUTHOR_ID = 10L;
    private static final long BOARD_ID = 5L;

    /** 守卫放行后立刻会撞上的哨兵（证明「已越过守卫」） */
    private static final String SENTINEL = "reached-board-lookup";

    private SensitiveWordMatcher matcher;
    private SensitiveContentGuard guard;
    private BoardService boardService;
    private PostServiceImpl postService;

    @BeforeEach
    void setUp() {
        // 静态基线留空：本用例只关心动态规则，避免环境变量基线与断言互相干扰
        matcher = new SensitiveWordMatcher("");
        guard = new SensitiveContentGuard(matcher);
        boardService = mock(BoardService.class);
        when(boardService.requireActiveById(anyLong())).thenThrow(new IllegalStateException(SENTINEL));

        postService = new PostServiceImpl(
                mock(PostMapper.class),
                mock(PostTagMapper.class),
                boardService,
                mock(TagService.class),
                mock(TagFollowService.class),
                mock(UserFacade.class),
                mock(PostViewService.class),
                guard,
                mock(ReviewPolicy.class),
                mock(MentionService.class),
                mock(ApplicationEventPublisher.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));
    }

    @Test
    void emptyLexiconLetsTheRequestThrough() {
        assertThatThrownBy(() -> postService.create(AUTHOR_ID, draft("这是一篇正常的技术文章")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(SENTINEL);

        verify(boardService).requireActiveById(BOARD_ID);
    }

    @Test
    void enablingTheWordHotBlocksTheVeryNextRequest() {
        // 初始放行
        assertThatThrownBy(() -> postService.create(AUTHOR_ID, draft("这是一篇正常的技术文章")))
                .isInstanceOf(IllegalStateException.class);

        // 管理员在治理端加词 → 协调器换掉同一个内核实例的动态规则
        assertThat(matcher.updateDynamicRules(
                List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L)).isTrue();

        assertThatThrownBy(() -> postService.create(AUTHOR_ID, draft("这里有违禁词")))
                .isInstanceOf(BizException.class)
                .hasMessage(SensitiveContentGuard.REJECT_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        // 命中即拒绝：既不查板块，也不进事务。计数 1 而非 0 —— 加词之前那次请求确实走到了板块查询，
        // 恰好证明「同一个入口、同一个实例，前后行为不同」，这才是热更新的意思。
        verify(boardService, times(1)).requireActiveById(anyLong());
    }

    @Test
    void removingTheWordRestoresPassThroughImmediately() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);

        assertThatThrownBy(() -> postService.create(AUTHOR_ID, draft("这里有违禁词")))
                .isInstanceOf(BizException.class);

        // 停用 / 删除走的是「全量替换为空集」，而不是增量删除——所以下一轮立刻恢复放行
        assertThat(matcher.updateDynamicRules(List.of(), 2L)).isTrue();
        assertThat(matcher.dynamicWordCount()).isZero();

        assertThatThrownBy(() -> postService.create(AUTHOR_ID, draft("这里有违禁词")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(SENTINEL);
    }

    /** 草稿（publish=false）：不触发先审后发判定，让哨兵成为唯一的分支判据 */
    private static PostCreateRequest draft(String content) {
        return new PostCreateRequest("一篇技术文章标题", content, BOARD_ID, List.of(), false);
    }
}
