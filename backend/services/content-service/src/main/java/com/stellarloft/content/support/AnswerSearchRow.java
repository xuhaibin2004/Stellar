package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 回答搜索结果行（带所属问题标题，用于跳转与上下文）。 */
@Getter
@Setter
public class AnswerSearchRow {
    private Long id;
    private Long questionId;
    private String questionTitle;
    private String contentExcerpt;
    private LocalDateTime createdAt;
    private Long authorId;
    private String authorUsername;
    private String authorNickname;
    private String authorAvatarUrl;
    private String authorRole;
}