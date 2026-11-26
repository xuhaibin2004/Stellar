package com.stellarloft.governance.service;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 待审数量汇总（帖子 / 问题 / 回答三个队列的角标）。
 * 计数字段一律 int（Long 会被全局 Jackson 序列化成字符串）。
 */
@Schema(description = "待审数量汇总")
public record ReviewCounts(

        @Schema(description = "待审帖子数")
        int post,

        @Schema(description = "待审问题数")
        int question,

        @Schema(description = "待审回答数")
        int answer,

        @Schema(description = "待审总数")
        int total
) {

    public static ReviewCounts of(int post, int question, int answer) {
        return new ReviewCounts(post, question, answer, post + question + answer);
    }
}