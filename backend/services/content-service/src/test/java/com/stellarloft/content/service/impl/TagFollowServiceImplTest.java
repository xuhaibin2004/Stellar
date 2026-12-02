package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagFollow;
import com.stellarloft.content.map.TagFollowMapper;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.vo.TagFollowResponse;
import com.stellarloft.content.vo.TagResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 标签关注服务的 Mockito 单测（V52）：锁序、幂等、上限判定顺序、停用拒绝与计数口径。
 *
 * <p>真正落库的语义（唯一键、COUNT 重算、合并迁移）在 {@link
 * com.stellarloft.content.map.TagFollowMigrationTest} 里用 H2 验证。
 */
class TagFollowServiceImplTest {

    private static final long USER = 7L;
    private static final long TAG = 1L;

    private TagFollowMapper tagFollowMapper;
    private TagService tagService;
    private UserFacade userService;
    private TagFollowServiceImpl service;

    @BeforeEach
    void setUp() {
        tagFollowMapper = mock(TagFollowMapper.class);
        tagService = mock(TagService.class);
        userService = mock(UserFacade.class);
        service = new TagFollowServiceImpl(tagFollowMapper, tagService, userService);
    }

    // ===== 关注 =====

    @Test
    void followLocksTheUserRangeBeforeInsertingAndBumpsTheCountOnce() {
        when(tagService.requireById(TAG)).thenReturn(tag(5, true), tag(6, true));
        when(tagFollowMapper.selectTagIdsByUserForUpdate(USER)).thenReturn(List.of(2L, 3L));

        TagFollowResponse response = service.follow(USER, TAG);

        assertThat(response.tagId()).isEqualTo(TAG);
        assertThat(response.following()).isTrue();
        assertThat(response.followerCount()).isEqualTo(6);
        verify(userService).requireActiveUser(USER);
        verify(tagService).adjustFollowerCount(TAG, 1);
        // 锁序是 TOCTOU 的全部保障：必须先拿到行锁再插入
        InOrder order = inOrder(tagFollowMapper);
        order.verify(tagFollowMapper).selectTagIdsByUserForUpdate(USER);
        order.verify(tagFollowMapper).insert(any(TagFollow.class));
    }

    @Test
    void followingAnAlreadyFollowedTagIsIdempotentAndDoesNotConsumeAQuotaSlot() {
        when(tagService.requireById(TAG)).thenReturn(tag(100, true));
        // 已经满额，且目标就在这 100 个里：重复关注必须成功（否则重复点击会误报超限）
        when(tagFollowMapper.selectTagIdsByUserForUpdate(USER))
                .thenReturn(LongStream.rangeClosed(1, TagFollow.MAX_FOLLOWING).boxed().toList());

        TagFollowResponse response = service.follow(USER, TAG);

        assertThat(response.following()).isTrue();
        assertThat(response.followerCount()).isEqualTo(100);
        verify(tagFollowMapper, never()).insert(any(TagFollow.class));
        verify(tagService, never()).adjustFollowerCount(anyLong(), anyInt());
    }

    @Test
    void the101stDistinctTagIsRejectedWithStateNotAllowed() {
        when(tagService.requireById(TAG)).thenReturn(tag(0, true));
        when(tagFollowMapper.selectTagIdsByUserForUpdate(USER))
                .thenReturn(LongStream.rangeClosed(2, TagFollow.MAX_FOLLOWING + 1).boxed().toList());

        assertThatThrownBy(() -> service.follow(USER, TAG))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("最多关注 " + TagFollow.MAX_FOLLOWING)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(tagFollowMapper, never()).insert(any(TagFollow.class));
        verify(tagService, never()).adjustFollowerCount(anyLong(), anyInt());
    }

    @Test
    void deactivatedTagIsRejectedBeforeTouchingTheFollowTable() {
        when(tagService.requireById(TAG)).thenReturn(tag(3, false));

        assertThatThrownBy(() -> service.follow(USER, TAG))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已停用")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verifyNoInteractions(tagFollowMapper);
        verify(tagService, never()).adjustFollowerCount(anyLong(), anyInt());
    }

    @Test
    void inactiveAccountIsRejectedBeforeAnyTagRead() {
        when(userService.requireActiveUser(USER)).thenThrow(new BizException(ErrorCode.ACCOUNT_DISABLED));

        assertThatThrownBy(() -> service.follow(USER, TAG))
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.ACCOUNT_DISABLED));
        verifyNoInteractions(tagFollowMapper, tagService);
    }

    @Test
    void duplicateKeyFromAConcurrentFollowIsTreatedAsAlreadyFollowed() {
        when(tagService.requireById(TAG)).thenReturn(tag(4, true));
        when(tagFollowMapper.selectTagIdsByUserForUpdate(USER)).thenReturn(List.of());
        when(tagFollowMapper.insert(any(TagFollow.class))).thenThrow(new DuplicateKeyException("uk_tag_follow"));

        TagFollowResponse response = service.follow(USER, TAG);

        assertThat(response.following()).isTrue();
        assertThat(response.followerCount()).isEqualTo(4);
        // 并发下另一个请求已经加过计数，这里不能再加
        verify(tagService, never()).adjustFollowerCount(anyLong(), anyInt());
    }

    // ===== 取关 =====

    @Test
    void unfollowDecrementsOnlyWhenARowWasActuallyDeleted() {
        when(tagFollowMapper.deleteByUserAndTag(USER, TAG)).thenReturn(1);
        when(tagService.findByIds(List.of(TAG))).thenReturn(Map.of(TAG, tag(4, true)));

        TagFollowResponse response = service.unfollow(USER, TAG);

        assertThat(response.following()).isFalse();
        assertThat(response.followerCount()).isEqualTo(4);
        verify(tagService).adjustFollowerCount(TAG, -1);
    }

    @Test
    void unfollowWithoutARowDoesNotTouchTheCount() {
        when(tagFollowMapper.deleteByUserAndTag(USER, TAG)).thenReturn(0);
        when(tagService.findByIds(List.of(TAG))).thenReturn(Map.of(TAG, tag(9, true)));

        assertThat(service.unfollow(USER, TAG).followerCount()).isEqualTo(9);
        verify(tagService, never()).adjustFollowerCount(anyLong(), anyInt());
    }

    @Test
    void unfollowOfADeletedTagStillSucceedsWithZeroCount() {
        when(tagFollowMapper.deleteByUserAndTag(USER, TAG)).thenReturn(0);
        when(tagService.findByIds(List.of(TAG))).thenReturn(Map.of());

        TagFollowResponse response = service.unfollow(USER, TAG);

        assertThat(response.following()).isFalse();
        assertThat(response.followerCount()).isZero();
        // 标签不存在不能抛 20004：幂等取关是「清理」语义
        verify(tagService, never()).requireById(anyLong());
    }

    @Test
    void unfollowAllowsDeactivatedTagsSoUsersCanCleanUp() {
        when(tagService.findByIds(List.of(TAG))).thenReturn(Map.of(TAG, tag(2, false)));
        when(tagFollowMapper.deleteByUserAndTag(USER, TAG)).thenReturn(1);

        assertThat(service.unfollow(USER, TAG).following()).isFalse();
        verify(tagService).adjustFollowerCount(TAG, -1);
    }

    // ===== 我的关注 =====

    @Test
    void pageFollowingShortCircuitsWhenNothingIsFollowed() {
        when(tagFollowMapper.countByUserId(USER)).thenReturn(0);

        PageResult<TagResponse> page = service.pageFollowing(USER, 2, 20);

        assertThat(page.list()).isEmpty();
        assertThat(page.total()).isZero();
        assertThat(page.page()).isEqualTo(2);
        verify(tagFollowMapper, never()).selectFollowingTags(anyLong(), anyInt(), anyInt());
    }

    @Test
    void pageFollowingMarksEveryItemAsFollowed() {
        when(tagFollowMapper.countByUserId(USER)).thenReturn(1);
        when(tagFollowMapper.selectFollowingTags(USER, 20, 20)).thenReturn(List.of(tag(7, false)));

        PageResult<TagResponse> page = service.pageFollowing(USER, 2, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.list()).singleElement().satisfies(item -> {
            assertThat(item.following()).isTrue();
            // 已停用标签也要返回，否则用户无法取关
            assertThat(item.active()).isFalse();
            assertThat(item.followerCount()).isEqualTo(7);
        });
    }

    // ===== 关注流 =====

    @Test
    void followingActiveTagIdsNeverQueriesForGuests() {
        assertThat(service.followingActiveTagIds(null)).isEmpty();
        verifyNoInteractions(tagFollowMapper);
    }

    @Test
    void followingActiveTagIdsPassesThroughTheMapperResult() {
        when(tagFollowMapper.selectActiveTagIdsByUser(USER)).thenReturn(List.of(1L, 4L));

        assertThat(service.followingActiveTagIds(USER)).containsExactly(1L, 4L);
    }

    private static Tag tag(int followerCount, boolean active) {
        Tag tag = new Tag();
        tag.setId(TAG);
        tag.setName("java");
        tag.setFollowerCount(followerCount);
        tag.setIsActive(active ? 1 : 0);
        return tag;
    }
}
