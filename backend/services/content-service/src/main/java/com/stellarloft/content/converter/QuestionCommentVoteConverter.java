package com.stellarloft.content.converter;

import com.stellarloft.content.entity.QuestionCommentVote;
import com.stellarloft.content.domain.vo.VoteDirection;

import java.time.LocalDateTime;

/** QuestionCommentVote 的 Entity ↔ 投票方向转换。 */
public final class QuestionCommentVoteConverter {

    private QuestionCommentVoteConverter() {
    }

    public static QuestionCommentVote toEntity(Long questionCommentId, Long userId, int value, LocalDateTime now) {
        QuestionCommentVote row = new QuestionCommentVote();
        row.setQuestionCommentId(questionCommentId);
        row.setUserId(userId);
        row.setValue(value);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return row;
    }

    public static String myVote(QuestionCommentVote row) {
        if (row == null || row.getValue() == null) {
            return VoteDirection.NONE.name();
        }
        return row.getValue() > 0 ? VoteDirection.UP.name() : VoteDirection.DOWN.name();
    }
}
