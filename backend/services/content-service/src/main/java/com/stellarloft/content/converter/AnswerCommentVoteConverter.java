package com.stellarloft.content.converter;

import com.stellarloft.content.entity.AnswerCommentVote;
import com.stellarloft.content.domain.vo.VoteDirection;

import java.time.LocalDateTime;

/** AnswerCommentVote 的 Entity ↔ 投票方向转换。 */
public final class AnswerCommentVoteConverter {

    private AnswerCommentVoteConverter() {
    }

    public static AnswerCommentVote toEntity(Long answerCommentId, Long userId, int value, LocalDateTime now) {
        AnswerCommentVote row = new AnswerCommentVote();
        row.setAnswerCommentId(answerCommentId);
        row.setUserId(userId);
        row.setValue(value);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return row;
    }

    public static String myVote(AnswerCommentVote row) {
        if (row == null || row.getValue() == null) {
            return VoteDirection.NONE.name();
        }
        return row.getValue() > 0 ? VoteDirection.UP.name() : VoteDirection.DOWN.name();
    }
}
