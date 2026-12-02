package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.vo.TagFollowResponse;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 标签接口（V52）：关注 / 取关 / 我关注的标签 / 详情带 following。
 *
 * <p>Controller 只做参数与 principal 的组装，登录校验在 Security 规则与 Service 层。
 */
class TagControllerTest {

    private static final AuthPrincipal USER = new AuthPrincipal(7L, "USER");

    private TagService tagService;
    private TagFollowService tagFollowService;
    private TagController controller;

    @BeforeEach
    void setUp() {
        tagService = mock(TagService.class);
        tagFollowService = mock(TagFollowService.class);
        controller = new TagController(tagService, tagFollowService);
    }

    @Test
    void followUsesTheAuthenticatedUser() {
        TagFollowResponse response = new TagFollowResponse(1L, true, 3);
        when(tagFollowService.follow(7L, 1L)).thenReturn(response);

        assertThat(controller.follow(1L, USER).data()).isSameAs(response);
        verify(tagFollowService).follow(7L, 1L);
    }

    @Test
    void unfollowUsesTheAuthenticatedUser() {
        TagFollowResponse response = new TagFollowResponse(1L, false, 2);
        when(tagFollowService.unfollow(7L, 1L)).thenReturn(response);

        assertThat(controller.unfollow(1L, USER).data()).isSameAs(response);
        verify(tagFollowService).unfollow(7L, 1L);
    }

    @Test
    void followingForwardsPagingToTheFollowService() {
        TagResponse item = new TagResponse(1L, "java", 0, 0, true, null, 3, true);
        when(tagFollowService.pageFollowing(7L, 2, 20)).thenReturn(new PageResult<>(List.of(item), 1, 2, 20));

        ApiResponse<PageResult<TagResponse>> response = controller.following(2, 20, USER);

        assertThat(response.data().list()).containsExactly(item);
        assertThat(response.data().page()).isEqualTo(2);
        verify(tagFollowService).pageFollowing(7L, 2, 20);
    }

    @Test
    void detailPassesTheViewerSoFollowingCanBeEchoed() {
        TagResponse detail = new TagResponse(1L, "java", 0, 0, true, null, 3, true);
        when(tagService.getById(1L, 7L)).thenReturn(detail);

        assertThat(controller.detail(1L, USER).data()).isSameAs(detail);
        verify(tagService).getById(1L, 7L);
    }

    @Test
    void detailForGuestsPassesNullViewer() {
        TagResponse detail = new TagResponse(1L, "java", 0, 0, true, null, 3, null);
        when(tagService.getById(1L, null)).thenReturn(detail);

        ApiResponse<TagResponse> response = controller.detail(1L, null);

        // 游客：following 为 null，前端据此隐藏关注按钮
        assertThat(response.data().following()).isNull();
        verify(tagService).getById(1L, null);
    }
}
