package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 管理员试词结果。
 *
 * <p><b>绝不回显命中位置或命中词</b>：与业务侧 {@code 400/10001} 的保密口径一致。
 * 管理员需要知道的是「拦不拦得住」与「大致哪一类词导致的」，而不是具体命中了哪几个字。
 *
 * <p>{@code matchedCategories} 只覆盖<b>动态词库</b>的分类：命中来自环境变量静态基线时
 * 该字段为空（静态词条没有分类可归）。这是刻意的，不为它臆造一个 {@code STATIC} 伪分类。
 */
@Schema(description = "管理员试词结果")
public record SensitiveWordDryRunResponse(

        @Schema(description = "是否命中")
        boolean hit,

        @Schema(description = "当前生效词条总数（静态基线 ∪ 动态词库）")
        int matcherWordCount,

        @Schema(description = "当前动态词库版本号")
        long dynamicVersion,

        @Schema(description = "命中的动态词条分类（命中来自静态基线时为空）")
        List<String> matchedCategories
) {

    public SensitiveWordDryRunResponse {
        matchedCategories = matchedCategories == null ? List.of() : List.copyOf(matchedCategories);
    }
}
