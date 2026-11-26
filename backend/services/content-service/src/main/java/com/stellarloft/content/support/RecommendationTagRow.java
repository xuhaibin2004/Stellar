package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

/** 候选帖的标签行（批量查询：t_post_tag + t_tag）。 */
@Getter
@Setter
public class RecommendationTagRow {
    private Long postId;
    private Long tagId;
    private String tagName;
}