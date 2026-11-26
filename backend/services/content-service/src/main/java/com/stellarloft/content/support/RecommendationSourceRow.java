package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

/** 相关推荐源帖行（只取 id / board_id / status；status 校验交给 Service）。 */
@Getter
@Setter
public class RecommendationSourceRow {
    private Long id;
    private Long boardId;
    private String status;
}