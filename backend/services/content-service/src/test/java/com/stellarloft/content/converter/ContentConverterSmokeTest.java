package com.stellarloft.content.converter;

import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Post;
import com.stellarloft.content.vo.BoardRef;
import com.stellarloft.content.vo.BoardResponse;
import com.stellarloft.content.vo.PostRef;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentConverterSmokeTest {

    @Test
    void postRefKeepsLockFlag() {
        Post post = new Post();
        post.setId(1L);
        post.setAuthorId(2L);
        post.setTitle("标题");
        post.setIsLocked(1);

        PostRef ref = PostConverter.toRef(post);

        assertEquals(1L, ref.id());
        assertTrue(ref.isLocked());
    }

    @Test
    void boardResponseMapsActiveFlag() {
        Board board = new Board();
        board.setId(3L);
        board.setSlug("general");
        board.setName("综合");
        board.setSortOrder(1);
        board.setPostCount(5);
        board.setQuestionCount(2);
        board.setIsActive(0);

        BoardResponse response = BoardConverter.toResponse(board);
        BoardRef ref = BoardConverter.toRef(board);

        assertFalse(response.active());
        assertEquals("general", ref.slug());
    }

    @Test
    void answerViewComputesScore() {
        Answer answer = new Answer();
        answer.setId(4L);
        answer.setQuestionId(5L);
        answer.setContentMd("正文");
        answer.setUpvoteCount(7);
        answer.setDownvoteCount(2);
        answer.setStatus("PUBLISHED");
        answer.setCreatedAt(LocalDateTime.now());

        assertEquals(5, AnswerConverter.toView(answer, null, "UP").score());
        assertEquals("UP", AnswerConverter.toView(answer, null, "UP").myVote());
        assertEquals(0, AnswerConverter.toView(answer, null, null).commentCount());
        assertEquals(List.of(), List.of());
    }
}
