package com.stellarloft.content.map;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UserAnswerRow {
    private Long id;
    private Long questionId;
    private Long questionAuthorId;
    private String status;
    private Integer isAccepted;
    private Integer upvoteCount;
}
