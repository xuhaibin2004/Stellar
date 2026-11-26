package com.stellarloft.content.converter;

import com.stellarloft.content.entity.Question;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.QuestionListItemResponse;
import com.stellarloft.content.vo.QuestionRef;

import java.util.List;

/** Question 的 Entity ↔ VO 转换。 */
public final class QuestionConverter {

    private QuestionConverter() {
    }

    public static QuestionRef toRef(Question question) {
        return new QuestionRef(question.getId(), question.getAuthorId(), question.getTitle(),
                question.getIsLocked() != null && question.getIsLocked() == 1);
    }

    public static QuestionListItemResponse toListItem(Question question,
                                                      PostListItemResponse.BoardBrief board,
                                                      List<PostListItemResponse.TagBrief> tags,
                                                      PostAuthorResponse author) {
        return new QuestionListItemResponse(question.getId(), question.getTitle(), question.getSummary(),
                board, tags, author, question.getAnswerCount(), question.getViewCount(),
                question.getAcceptedAnswerId() != null, question.getAcceptedAnswerId(),
                question.getCreatedAt(), flag(question.getIsPinned()), flag(question.getIsFeatured()),
                flag(question.getIsLocked()), question.getStatus());
    }

    private static Boolean flag(Integer value) {
        return value != null && value == 1;
    }
}
