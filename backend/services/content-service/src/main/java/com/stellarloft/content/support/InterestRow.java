package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

/**
 * 兴趣画像行（近 180 天点赞 / 收藏聚合）。
 *
 * <p>板块查询只填 boardId（tagId 为 null），标签查询只填 tagId（boardId 为 null）；
 * weight 是 SUM(常量 1 / 3) 的结果，MySQL 返回 DECIMAL / BIGINT，用 Long 接。
 */
@Getter
@Setter
public class InterestRow {
    private Long boardId;
    private Long tagId;
    private Long weight;
}