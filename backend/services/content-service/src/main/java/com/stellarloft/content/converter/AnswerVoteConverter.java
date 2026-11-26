package com.stellarloft.content.converter;

import com.stellarloft.content.entity.AnswerVote;
import com.stellarloft.content.domain.vo.VoteDirection;

import java.time.LocalDateTime;

/** AnswerVote 的 Entity ↔ 投票方向转换。 */
public final class AnswerVoteConverter {

    private AnswerVoteConverter() {
    }

    public static AnswerVote toEntity(Long answerId, Long userId, int value, LocalDateTime now) {
        AnswerVote row = new AnswerVote();
        row.setAnswerId(answerId);
        row.setUserId(userId);
        row.setValue(value);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return row;
    }

    public static String myVote(AnswerVote row) {
        if (row == null || row.getValue() == null) {
            return VoteDirection.NONE.name();
        }
        return row.getValue() > 0 ? VoteDirection.UP.name() : VoteDirection.DOWN.name();
    }
}
