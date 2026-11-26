package com.stellarloft.content.domain.service;

/**
 * 推荐流单条打分结果。
 *
 * @param score       最终分数（互动原始分 × 时间新鲜度 + 个性化加成）
 * @param reasonType  理由类型（按 FOLLOWING &gt; INTEREST_TAG &gt; INTEREST_BOARD &gt; FEATURED &gt; FRESH 取最高）
 * @param reasonTagId 理由为 INTEREST_TAG 时命中的标签 ID（其余为 null）
 */
public record FeedScore(double score, RecommendationReasonType reasonType, Long reasonTagId) {
}