package com.stellarloft.content.support;

import java.time.LocalDateTime;

/**
 * 搜索内容过滤参数（{@code SearchMapper} 的 {@code @Param("f")} 参数对象）。
 *
 * <p>{@code fromInclusive / toExclusive} 是服务端换算后的自然日闭开区间
 * {@code [from 00:00, to+1 00:00)}：按服务端写入 DATETIME 的同一时区解释，不做时区换算。
 * {@link #none()} 等价于无过滤——Mapper 过滤片段全部不渲染，SQL 与未过滤逐字一致。
 * 仅内容类型（post / question / answer）使用本对象；user / tag 查询不接收。
 */
public record SearchFilter(Long boardId, Long tagId, Long authorId,
                           LocalDateTime fromInclusive, LocalDateTime toExclusive, Boolean solved) {

    public static SearchFilter none() {
        return new SearchFilter(null, null, null, null, null, null);
    }

    /** 请求是否未携带任何内容过滤参数（含日期边界均已换算的字段） */
    public boolean isEmpty() {
        return boardId == null && tagId == null && authorId == null
                && fromInclusive == null && toExclusive == null && solved == null;
    }
}
