package com.stellarloft.content.service;

import com.stellarloft.common.storage.FileStorage;
import com.stellarloft.content.map.AccountPurgeMapper;
import com.stellarloft.content.map.AnswerVoteRow;
import com.stellarloft.content.map.PostInteractionRow;
import com.stellarloft.content.map.QuestionAnswerRow;
import com.stellarloft.content.map.UserAnswerRow;
import com.stellarloft.content.map.UserUploadMapper;
import com.stellarloft.identity.api.AnswerCountDelta;
import com.stellarloft.identity.api.AnswerInteractionRevocation;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.api.PostInteractionRevocation;
import com.stellarloft.identity.api.ReputationAdjustment;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentAccountPurgeServiceTest {

    private final AccountPurgeMapper purgeMapper = mock(AccountPurgeMapper.class);
    private final UserUploadMapper uploadMapper = mock(UserUploadMapper.class);
    private final FileStorage fileStorage = mock(FileStorage.class);
    private final ContentAccountPurgeService service =
            new ContentAccountPurgeService(purgeMapper, uploadMapper, fileStorage);

    @Test
    void deletesOwnedContentAndReturnsCrossDomainAdjustments() {
        when(purgeMapper.selectPostIdsByAuthor(7L)).thenReturn(List.of(10L));
        when(purgeMapper.selectQuestionIdsByAuthor(7L)).thenReturn(List.of(20L));
        when(purgeMapper.selectAnswerIdsByAuthor(7L)).thenReturn(List.of(30L));
        when(purgeMapper.selectAnswerIdsByQuestionIds(List.of(20L))).thenReturn(List.of(31L));
        when(purgeMapper.selectAffectedPostIds(7L)).thenReturn(List.of(10L, 40L));
        when(purgeMapper.selectAffectedQuestionIds(7L)).thenReturn(List.of(20L, 50L));
        when(purgeMapper.selectAffectedAnswerIds(7L)).thenReturn(List.of(30L, 31L));
        when(purgeMapper.selectLikesByUser(7L)).thenReturn(List.of(row(40L, 99L, 2)));
        when(purgeMapper.selectFavoritesByUser(7L)).thenReturn(List.of(row(40L, 99L, 1)));
        when(purgeMapper.selectAnswerUpvotesByUser(7L)).thenReturn(List.of(vote(60L, 77L, 3)));
        when(purgeMapper.selectUserAnswers(7L)).thenReturn(List.of(userAnswer(30L, 88L, "PUBLISHED")));
        when(purgeMapper.selectAnswersByQuestionIds(List.of(20L)))
                .thenReturn(List.of(questionAnswer(31L, 99L, "PUBLISHED", 4, 1)));
        when(uploadMapper.findPaths(7L, "content")).thenReturn(List.of("/uploads/posts/a.png"));
        when(purgeMapper.selectPostContentByAuthor(7L))
                .thenReturn(List.of("![x](/uploads/posts/b.png)"));

        ContentPurgeResult result = service.purge(7L);
        service.deleteUploadFiles(result.uploadPaths());

        assertThat(result.posts()).isEqualTo(1);
        assertThat(result.questions()).isEqualTo(1);
        assertThat(result.answers()).isEqualTo(2);
        assertThat(result.postRevocations())
                .containsExactly(new PostInteractionRevocation(99L, 40L, 2, 1));
        assertThat(result.answerRevocations())
                .contains(new AnswerInteractionRevocation(99L, 31L, 4),
                        new AnswerInteractionRevocation(77L, 60L, 3));
        assertThat(result.answerCountDeltas()).containsExactly(new AnswerCountDelta(99L, -1));
        assertThat(result.reputationAdjustments()).contains(
                new ReputationAdjustment(99L, "ANSWER_ACCEPT_CANCELED", "ANSWER", 31L),
                new ReputationAdjustment(88L, "QUESTION_ANSWER_RETRACTED", "ANSWER", 30L));
        assertThat(result.uploadPaths())
                .containsExactlyInAnyOrder("/uploads/posts/a.png", "/uploads/posts/b.png");
        verify(fileStorage).delete("/uploads/posts/a.png");
        verify(fileStorage).delete("/uploads/posts/b.png");
        verify(purgeMapper).logicalDeletePosts(List.of(10L));
        verify(purgeMapper).logicalDeleteQuestions(List.of(20L));
        verify(purgeMapper).logicalDeleteAnswers(List.of(30L, 31L));
        verify(uploadMapper).deleteByUser(7L, "content");
        verify(purgeMapper).recomputePostCounters(List.of(10L, 40L));
        verify(purgeMapper).recomputeQuestionCounters(List.of(20L, 50L));
        verify(purgeMapper).recomputeAnswerCounters(List.of(30L, 31L));
    }

    @Test
    void deletesTagFollowsBeforeRecomputingFollowerCounts() {
        // V52：注销时关注的标签行要删掉，follower_count 必须 COUNT 重算，否则永久虚高
        when(purgeMapper.selectFollowedTagIdsByUser(7L)).thenReturn(List.of(4L, 3L, 4L));

        service.purge(7L);

        // 采集 → 删除 → 重算，顺序不能反（先删就取不到重算范围）
        InOrder order = inOrder(purgeMapper);
        order.verify(purgeMapper).selectFollowedTagIdsByUser(7L);
        order.verify(purgeMapper).deleteTagFollowsByUser(7L);
        order.verify(purgeMapper).recomputeTagFollowerCounts(List.of(4L, 3L));
    }

    @Test
    void tagFollowCleanupIsSkippedWhenNothingWasFollowed() {
        when(purgeMapper.selectFollowedTagIdsByUser(7L)).thenReturn(List.of());

        service.purge(7L);

        verify(purgeMapper).deleteTagFollowsByUser(7L);
        verify(purgeMapper, never()).recomputeTagFollowerCounts(any());
    }

    private static PostInteractionRow row(Long postId, Long authorId, int count) {
        PostInteractionRow row = new PostInteractionRow();
        row.setPostId(postId);
        row.setAuthorId(authorId);
        row.setCnt(count);
        return row;
    }

    private static AnswerVoteRow vote(Long answerId, Long authorId, int count) {
        AnswerVoteRow row = new AnswerVoteRow();
        row.setAnswerId(answerId);
        row.setAuthorId(authorId);
        row.setCnt(count);
        return row;
    }

    private static UserAnswerRow userAnswer(Long id, Long questionAuthorId, String status) {
        UserAnswerRow row = new UserAnswerRow();
        row.setId(id);
        row.setQuestionAuthorId(questionAuthorId);
        row.setStatus(status);
        return row;
    }

    private static QuestionAnswerRow questionAnswer(Long id, Long authorId, String status,
                                                    int upvotes, int accepted) {
        QuestionAnswerRow row = new QuestionAnswerRow();
        row.setId(id);
        row.setAuthorId(authorId);
        row.setStatus(status);
        row.setUpvoteCount(upvotes);
        row.setIsAccepted(accepted);
        return row;
    }
}
