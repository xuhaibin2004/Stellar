package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 标签搜索结果行。 */
@Getter
@Setter
public class TagSearchRow {
    private Long id;
    private String name;
    private Integer postCount;
    private Integer questionCount;
    private LocalDateTime createdAt;
}