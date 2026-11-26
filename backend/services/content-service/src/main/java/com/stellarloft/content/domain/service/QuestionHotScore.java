package com.stellarloft.content.domain.service;

import com.stellarloft.content.map.QuestionMapper;

/**
 * 问题热度权重（纯常量与计算，便于单测与文档对齐）。
 *
 * <p>口径：浏览 1 / 回答 20 / 采纳 50，<b>无时间衰减</b>。
 * 运行时的增量由 {@code QuestionMapper} 的原子 SQL 维护（同一份权重写死在 SQL 里），
 * 这里只负责「按当前计数算出的应有分值」，供测试断言不变式：
 * {@code hot_score == 浏览数 + 20 * 回答数 + 50 * (是否已采纳)}。
 */
public final class QuestionHotScore {

    /** 每次浏览 +1 */
    public static final int VIEW_WEIGHT = 1;

    /** 每条回答 +20 */
    public static final int ANSWER_WEIGHT = 20;

    /** 被采纳 +50 */
    public static final int ACCEPT_WEIGHT = 50;

    private QuestionHotScore() {
    }

    /**
     * 按当前计数计算应有热度。
     *
     * @param viewCount   浏览数
     * @param answerCount 未删除回答数
     * @param solved      是否已有采纳回答
     */
    public static int of(int viewCount, int answerCount, boolean solved) {
        return viewCount * VIEW_WEIGHT
                + answerCount * ANSWER_WEIGHT
                + (solved ? ACCEPT_WEIGHT : 0);
    }
}
