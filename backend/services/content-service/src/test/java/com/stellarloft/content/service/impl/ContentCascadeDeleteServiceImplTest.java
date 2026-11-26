package com.stellarloft.content.service.impl;

import com.stellarloft.content.map.AccountPurgeMapper;
import com.stellarloft.content.map.ContentCascadeDeleteMapper;
import com.stellarloft.content.support.view.ViewCounter;
import com.stellarloft.content.support.view.ViewDailyBuffer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentCascadeDeleteServiceImplTest {

    private AccountPurgeMapper purgeMapper;
    private ContentCascadeDeleteMapper cascadeMapper;
    private ViewCounter viewCounter;
    private ViewDailyBuffer viewDailyBuffer;
    private ContentCascadeDeleteServiceImpl service;

    @BeforeEach
    void setUp() {
        purgeMapper = mock(AccountPurgeMapper.class);
        cascadeMapper = mock(ContentCascadeDeleteMapper.class);
        viewCounter = mock(ViewCounter.class);
        viewDailyBuffer = mock(ViewDailyBuffer.class);
        service = new ContentCascadeDeleteServiceImpl(purgeMapper, cascadeMapper, viewCounter, viewDailyBuffer);
    }

    @Test
    void deletesWholeCommentTreesAndTheirVotes() {
        when(cascadeMapper.selectPostCommentTree(1L)).thenReturn(List.of(1L, 2L, 3L, 4L));
        when(cascadeMapper.selectAnswerCommentTree(1L)).thenReturn(List.of(1L, 2L, 3L, 4L));
        when(cascadeMapper.selectQuestionCommentTree(1L)).thenReturn(List.of(1L, 2L, 3L, 4L));

        assertThat(service.deletePostComment(1L)).isEqualTo(4);
        assertThat(service.deleteAnswerComment(1L)).isEqualTo(4);
        assertThat(service.deleteQuestionComment(1L)).isEqualTo(4);

        verify(purgeMapper).logicalDeletePostComments(List.of(1L, 2L, 3L, 4L));
        verify(purgeMapper).deleteCommentVotesByCommentIds(List.of(1L, 2L, 3L, 4L));
        verify(purgeMapper).logicalDeleteAnswerComments(List.of(1L, 2L, 3L, 4L));
        verify(purgeMapper).deleteAnswerCommentVotesByCommentIds(List.of(1L, 2L, 3L, 4L));
        verify(purgeMapper).logicalDeleteQuestionComments(List.of(1L, 2L, 3L, 4L));
        verify(purgeMapper).deleteQuestionCommentVotesByCommentIds(List.of(1L, 2L, 3L, 4L));
    }

    @Test
    void deletesPostInteractionsWithoutAdjustingCounters() {
        when(purgeMapper.selectPostCommentIdsByPostIds(List.of(10L))).thenReturn(List.of(11L, 12L));

        service.deletePost(10L);

        verify(purgeMapper).deletePostTags(List.of(10L));
        verify(purgeMapper).deletePostLikesByPostIds(List.of(10L));
        verify(purgeMapper).deletePostFavoritesByPostIds(List.of(10L));
        verify(purgeMapper).deletePostViewsByPostIds(List.of(10L));
        verify(purgeMapper).logicalDeletePosts(List.of(10L));
        verify(purgeMapper, never()).recomputePostCounters(anyList());
    }

    @Test
    void deletingQuestionClearsAcceptedAnswersAndDeletesVotesAndComments() {
        when(purgeMapper.selectAnswerIdsByQuestionIds(List.of(20L))).thenReturn(List.of(30L, 31L));
        when(purgeMapper.selectAnswerCommentIdsByAnswerIds(List.of(30L, 31L))).thenReturn(List.of(40L));
        when(purgeMapper.selectQuestionCommentIdsByQuestionIds(List.of(20L))).thenReturn(List.of(50L));

        service.deleteQuestion(20L);

        verify(purgeMapper).logicalDeleteAnswerComments(List.of(40L));
        verify(purgeMapper).logicalDeleteQuestionComments(List.of(50L));
        verify(purgeMapper).logicalDeleteAnswers(List.of(30L, 31L));
        verify(purgeMapper).deleteAnswerCommentVotesByCommentIds(List.of(40L));
        verify(purgeMapper).deleteQuestionCommentVotesByCommentIds(List.of(50L));
        verify(purgeMapper).deleteAnswerVotesByAnswerIds(List.of(30L, 31L));
        verify(purgeMapper).clearAcceptedAnswers(List.of(30L, 31L));
        verify(purgeMapper).deleteQuestionTags(List.of(20L));
        verify(purgeMapper).deleteQuestionViewsByQuestionIds(List.of(20L));
        verify(purgeMapper).logicalDeleteQuestions(List.of(20L));
        verify(purgeMapper, never()).recomputeQuestionCounters(anyList());
    }

    @Test
    void deletingAcceptedAnswerClearsQuestionPointerBeforeSoftDelete() {
        when(purgeMapper.selectAnswerCommentIdsByAnswerIds(List.of(30L))).thenReturn(List.of(40L));

        service.deleteAnswer(30L);

        verify(purgeMapper).deleteAnswerVotesByAnswerIds(List.of(30L));
        verify(purgeMapper).clearAcceptedAnswers(List.of(30L));
        verify(purgeMapper).logicalDeleteAnswers(List.of(30L));
        verify(purgeMapper, never()).recomputeAnswerCounters(anyList());
    }

    @Test
    void repeatedCommentTreeDeleteReturnsZeroAndDoesNotTouchRowsAgain() {
        Set<Long> live = new HashSet<>(List.of(1L, 2L, 3L, 4L, 5L));
        AtomicInteger deletedCalls = new AtomicInteger();
        when(cascadeMapper.selectPostCommentTree(1L)).thenAnswer(invocation ->
                live.stream().filter(id -> id == 1L || id <= 5L).sorted().toList());
        when(purgeMapper.logicalDeletePostComments(anyList())).thenAnswer(invocation -> {
            List<Long> ids = invocation.getArgument(0);
            deletedCalls.incrementAndGet();
            return (int) ids.stream().filter(live::remove).count();
        });

        assertThat(service.deletePostComment(1L)).isEqualTo(5);
        when(cascadeMapper.selectPostCommentTree(1L)).thenReturn(List.of());
        assertThat(service.deletePostComment(1L)).isZero();

        assertThat(deletedCalls).hasValue(1);
        verify(purgeMapper, times(1)).logicalDeletePostComments(anyList());
        verify(purgeMapper, times(1)).deleteCommentVotesByCommentIds(List.of(1L, 2L, 3L, 4L, 5L));
    }

    @Test
    void batchesLargeCommentTreesAtFiveHundred() {
        List<Long> ids = LongStream.rangeClosed(1, 1001).boxed().toList();
        when(cascadeMapper.selectPostCommentTree(1L)).thenReturn(ids);
        when(cascadeMapper.selectAnswerCommentTree(1L)).thenReturn(ids);
        when(cascadeMapper.selectQuestionCommentTree(1L)).thenReturn(ids);

        assertThat(service.deletePostComment(1L)).isEqualTo(1001);
        assertThat(service.deleteAnswerComment(1L)).isEqualTo(1001);
        assertThat(service.deleteQuestionComment(1L)).isEqualTo(1001);

        ArgumentCaptor<List<Long>> captor = batchCaptor();
        verify(purgeMapper, times(3)).logicalDeletePostComments(captor.capture());
        assertBatches(captor);
        captor = batchCaptor();
        verify(purgeMapper, times(3)).deleteCommentVotesByCommentIds(captor.capture());
        assertBatches(captor);
        captor = batchCaptor();
        verify(purgeMapper, times(3)).logicalDeleteAnswerComments(captor.capture());
        assertBatches(captor);
        captor = batchCaptor();
        verify(purgeMapper, times(3)).deleteAnswerCommentVotesByCommentIds(captor.capture());
        assertBatches(captor);
        captor = batchCaptor();
        verify(purgeMapper, times(3)).logicalDeleteQuestionComments(captor.capture());
        assertBatches(captor);
        captor = batchCaptor();
        verify(purgeMapper, times(3)).deleteQuestionCommentVotesByCommentIds(captor.capture());
        assertBatches(captor);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<Long>> batchCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    @SuppressWarnings("unchecked")
    private void assertBatches(ArgumentCaptor<List<Long>> captor) {
        assertThat(captor.getAllValues()).hasSize(3);
        assertThat(captor.getAllValues()).extracting(List::size).containsExactly(500, 500, 1);
        assertThat(captor.getAllValues().get(0).get(0)).isEqualTo(1L);
        assertThat(captor.getAllValues().get(1).get(0)).isEqualTo(501L);
        assertThat(captor.getAllValues().get(2).get(0)).isEqualTo(1001L);
    }
}
