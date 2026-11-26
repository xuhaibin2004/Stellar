package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 问题搜索结果行。 */
@Getter
@Setter
public class QuestionSearchRow {
    private Long id;
    private String title;
    private String contentExcerpt;
    private LocalDateTime createdAt;
    private Long boardId;
    private String boardName;
    private Long authorId;
    private String authorUsername;
    private String authorNickname;
    private String authorAvatarUrl;
    private String authorRole;
    private Integer viewCount;
    private Integer answerCount;
    private Long acceptedAnswerId;
}