package com.stellarloft.content.domain.service;

/**
 * 相关推荐单条打分结果。
 *
 * @param score       最终分数（互动原始分 × 时间新鲜度 + 相似性加成）
 * @param reasonType  理由类型（SAME_TAG &gt; SAME_BOARD &gt; FRESH）
 * @param reasonTagId 理由为 SAME_TAG 时共享标签中 ID 最小者（其余为 null）
 */
public record RelatedScore(double score, RecommendationReasonType reasonType, Long reasonTagId) {
}