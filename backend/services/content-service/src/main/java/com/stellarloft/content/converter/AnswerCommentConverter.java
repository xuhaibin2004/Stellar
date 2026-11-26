package com.stellarloft.content.converter;
import com.stellarloft.common.util.TextSnippets;

import com.stellarloft.content.entity.AnswerComment;
import com.stellarloft.content.vo.AnswerCommentRef;
import com.stellarloft.content.vo.AnswerCommentView;
import com.stellarloft.content.vo.PostAuthorResponse;

import java.util.List;

/** AnswerComment 的 Entity ↔ VO 转换。 */
public final class AnswerCommentConverter {

    private AnswerCommentConverter() {
    }

    public static AnswerCommentRef toRef(AnswerComment comment, Long questionId) {
        return new AnswerCommentRef(comment.getId(), comment.getAnswerId(), questionId,
                comment.getAuthorId(), summary(comment.getContent()));
    }

    public static AnswerCommentView toView(AnswerComment comment, PostAuthorResponse author,
                                           AnswerCommentView.ReplyToUser replyToUser,
                                           int replyCount, List<AnswerCommentView> replies, String myVote) {
        int up = comment.getUpvoteCount() == null ? 0 : comment.getUpvoteCount();
        int down = comment.getDownvoteCount() == null ? 0 : comment.getDownvoteCount();
        return new AnswerCommentView(comment.getId(), comment.getContent(), author, comment.getCreatedAt(),
                replyToUser, replyCount, replies, up, down, up - down,
                myVote == null ? "NONE" : myVote);
    }

    private static String summary(String content) {
        return TextSnippets.of(content, TextSnippets.REPORT_SNIPPET_LENGTH);
    }
}
