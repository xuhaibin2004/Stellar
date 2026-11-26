package com.stellarloft.content.converter;
import com.stellarloft.common.util.TextSnippets;

import com.stellarloft.content.entity.QuestionComment;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.vo.QuestionCommentRef;
import com.stellarloft.content.vo.QuestionCommentView;

import java.util.List;

/** QuestionComment 的 Entity ↔ VO 转换。 */
public final class QuestionCommentConverter {

    private QuestionCommentConverter() {
    }

    public static QuestionCommentRef toRef(QuestionComment comment) {
        return new QuestionCommentRef(comment.getId(), comment.getQuestionId(), comment.getAuthorId(),
                summary(comment.getContent()));
    }

    public static QuestionCommentView toView(QuestionComment comment, PostAuthorResponse author,
                                             QuestionCommentView.ReplyToUser replyToUser,
                                             int replyCount, List<QuestionCommentView> replies, String myVote) {
        int up = comment.getUpvoteCount() == null ? 0 : comment.getUpvoteCount();
        int down = comment.getDownvoteCount() == null ? 0 : comment.getDownvoteCount();
        return new QuestionCommentView(comment.getId(), comment.getContent(), author, comment.getCreatedAt(),
                replyToUser, replyCount, replies, up, down, up - down,
                myVote == null ? "NONE" : myVote);
    }

    private static String summary(String content) {
        return TextSnippets.of(content, TextSnippets.REPORT_SNIPPET_LENGTH);
    }
}
