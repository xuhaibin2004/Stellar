package com.stellarloft.content.domain.service;

/**
 * 推荐理由类型（wire 值为枚举名的大写字符串）。
 *
 * <p>推荐流只会出现前五种；相关推荐只会出现 SAME_TAG / SAME_BOARD（极端情况 FRESH，
 * 前端按普通文案「近期热门」显示）。
 */
public enum RecommendationReasonType {
    /** 你关注的人发布了这篇 */
    FOLLOWING,
    /** 你常看的标签 */
    INTEREST_TAG,
    /** 你常看的板块 */
    INTEREST_BOARD,
    /** 近期精选 */
    FEATURED,
    /** 近期热门 */
    FRESH,
    /** 相关推荐：同标签 */
    SAME_TAG,
    /** 相关推荐：同板块 */
    SAME_BOARD
}