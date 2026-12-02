package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/**
 * 搜索过滤条件回显：规范化后的请求原值，null 表示未启用该条件。
 * 前端据此知道当前哪些条件真正生效（概览接口为宽松口径，仅部分类型受条件影响）。
 */
@Schema(description = "搜索过滤条件回显")
public record SearchFilterEcho(
        @Schema(description = "板块过滤") Long boardId,
        @Schema(description = "标签过滤") Long tagId,
        @Schema(description = "作者过滤") Long authorId,
        @Schema(description = "发布起始日（含当天）") LocalDate from,
        @Schema(description = "发布截止日（含当天）") LocalDate to,
        @Schema(description = "是否已解决过滤（仅 question / answer 生效）") Boolean solved
) {

    /** 由 Mapper 层换算后的闭开区间还原请求原值（toExclusive −1 天即请求的截止日） */
    public static SearchFilterEcho of(Long boardId, Long tagId, Long authorId,
                                      java.time.LocalDateTime fromInclusive,
                                      java.time.LocalDateTime toExclusive, Boolean solved) {
        return new SearchFilterEcho(boardId, tagId, authorId,
                fromInclusive == null ? null : fromInclusive.toLocalDate(),
                toExclusive == null ? null : toExclusive.minusDays(1).toLocalDate(),
                solved);
    }
}
