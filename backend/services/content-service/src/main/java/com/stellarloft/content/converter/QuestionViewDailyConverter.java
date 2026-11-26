package com.stellarloft.content.converter;

import com.stellarloft.content.entity.QuestionViewDaily;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** QuestionViewDaily 的 Entity 装配。 */
public final class QuestionViewDailyConverter {

    private QuestionViewDailyConverter() {
    }

    public static QuestionViewDaily toEntity(Long questionId, String viewerKey, LocalDate viewDate, LocalDateTime now) {
        QuestionViewDaily row = new QuestionViewDaily();
        row.setQuestionId(questionId);
        row.setViewerKey(viewerKey);
        row.setViewDate(viewDate);
        row.setCreatedAt(now);
        return row;
    }
}
