package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

/** 标签联想行。 */
@Getter
@Setter
public class TagSuggestRow {
    private Long id;
    private String name;
    private Integer postCount;
    private Integer questionCount;
}