package com.stellarloft.content.converter;

import com.stellarloft.content.entity.QuestionTag;

import java.time.LocalDateTime;

/** QuestionTag 的 Entity 装配。 */
public final class QuestionTagConverter {

    private QuestionTagConverter() {
    }

    public static QuestionTag toEntity(Long questionId, Long tagId, LocalDateTime now) {
        QuestionTag row = new QuestionTag();
        row.setQuestionId(questionId);
        row.setTagId(tagId);
        row.setCreatedAt(now);
        return row;
    }
}
