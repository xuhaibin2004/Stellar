package com.stellarloft.content.map;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class QuestionAnswerRow {
    private Long id;
    private Long authorId;
    private String status;
    private Integer isAccepted;
    private Integer upvoteCount;
}
