package com.stellarloft.content.converter;
import com.stellarloft.common.util.MarkdownSummary;
import com.stellarloft.common.util.TextSnippets;

import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.AnswerView;
import com.stellarloft.content.vo.PostAuthorResponse;

/** Answer 的 Entity ↔ VO 转换。 */
public final class AnswerConverter {

    private AnswerConverter() {
    }

    public static AnswerRef toRef(Answer answer) {
        return new AnswerRef(answer.getId(), answer.getQuestionId(), answer.getAuthorId(),
                summary(answer.getContentMd()), answer.getStatus());
    }

    public static AnswerView toView(Answer answer, PostAuthorResponse author, String myVote) {
        int up = answer.getUpvoteCount() == null ? 0 : answer.getUpvoteCount();
        int down = answer.getDownvoteCount() == null ? 0 : answer.getDownvoteCount();
        return new AnswerView(answer.getId(), answer.getQuestionId(), answer.getContentMd(), author,
                answer.getIsAccepted() != null && answer.getIsAccepted() == 1,
                answer.getCreatedAt(), answer.getUpdatedAt(), answer.getLastEditedAt(),
                answer.getStatus(), answer.getReviewNote(), up, down, up - down,
                myVote == null ? "NONE" : myVote,
                answer.getCommentCount() == null ? 0 : answer.getCommentCount());
    }

    private static String summary(String content) {
        return TextSnippets.of(MarkdownSummary.of(content), TextSnippets.REPORT_SNIPPET_LENGTH);
    }
}
