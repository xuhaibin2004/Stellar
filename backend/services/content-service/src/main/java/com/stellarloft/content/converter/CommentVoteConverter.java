package com.stellarloft.content.converter;

import com.stellarloft.content.entity.CommentVote;
import com.stellarloft.content.domain.vo.VoteDirection;

import java.time.LocalDateTime;

/** CommentVote 的 Entity ↔ 投票方向转换。 */
public final class CommentVoteConverter {

    private CommentVoteConverter() {
    }

    public static CommentVote toEntity(Long commentId, Long userId, int value, LocalDateTime now) {
        CommentVote row = new CommentVote();
        row.setCommentId(commentId);
        row.setUserId(userId);
        row.setValue(value);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return row;
    }

    public static String myVote(CommentVote row) {
        if (row == null || row.getValue() == null) {
            return VoteDirection.NONE.name();
        }
        return row.getValue() > 0 ? VoteDirection.UP.name() : VoteDirection.DOWN.name();
    }
}
