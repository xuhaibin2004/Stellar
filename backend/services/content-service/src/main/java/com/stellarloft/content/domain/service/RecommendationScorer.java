package com.stellarloft.content.domain.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

/**
 * 推荐打分（纯函数，不读库、不取当前时间）。
 *
 * <p>时间衰减：freshness = 1 / (ageHours + 2) ^ 0.7。
 * 互动原始分：浏览 1 / 点赞 5 / 收藏 10 / 评论 15 + 基础 5。
 * 个性化加成：关注作者 +25；兴趣标签（取候选帖标签里权重最高者）min(weight,5)*6；
 * 兴趣板块 min(weight,5)*3；加精 +8。
 * 相关推荐：共享标签数 * 8 + 同板块 5 + 加精 4。
 *
 * <p>理由优先级：FOLLOWING &gt; INTEREST_TAG &gt; INTEREST_BOARD &gt; FEATURED &gt; FRESH；
 * 相关推荐：SAME_TAG &gt; SAME_BOARD &gt; FRESH。
 */
public final class RecommendationScorer {

    /** 时间衰减重力（Hacker News 式） */
    public static final double GRAVITY = 0.7;
    /** 互动原始分基础值：零互动内容也有一个可排序的下限 */
    public static final int BASE_ENGAGEMENT = 5;
    /** 关注作者的个性化加成：最强的显式兴趣信号 */
    public static final int FOLLOWING_BOOST = 25;
    /** 加精内容的推荐加成 */
    public static final int FEATURED_BOOST = 8;
    /** 兴趣标签每单位权重加成 */
    public static final int TAG_BOOST_UNIT = 6;
    /** 兴趣板块每单位权重加成 */
    public static final int BOARD_BOOST_UNIT = 3;
    /** 兴趣权重截断上限：避免「点赞 500 次 Java」把分数拉到不可解释 */
    public static final int WEIGHT_CAP = 5;
    /** 相关推荐每共享一个标签的加成 */
    public static final int RELATED_TAG_UNIT = 8;
    /** 相关推荐同板块加成 */
    public static final int RELATED_BOARD_BOOST = 5;
    /** 相关推荐加精加成 */
    public static final int RELATED_FEATURED_BOOST = 4;

    private RecommendationScorer() {
    }

    /** 时间新鲜度；publishedAt 为空按「刚发布」处理，未来时间按 0 小时处理。 */
    public static double freshness(LocalDateTime publishedAt, LocalDateTime now) {
        if (publishedAt == null || now == null) {
            return 1.0;
        }
        double hours = Duration.between(publishedAt, now).toMinutes() / 60.0;
        if (hours < 0) {
            hours = 0;
        }
        return 1.0 / Math.pow(hours + 2, GRAVITY);
    }

    /** 互动原始分（不含时间衰减与个性化）。 */
    public static double engagement(int viewCount, int likeCount, int favoriteCount, int commentCount) {
        return BASE_ENGAGEMENT
                + Math.max(0, viewCount)
                + Math.max(0, likeCount) * 5L
                + Math.max(0, favoriteCount) * 10L
                + Math.max(0, commentCount) * 15L;
    }

    /** 推荐流打分：互动 × 新鲜度 + 关注 / 兴趣标签 / 兴趣板块 / 加精加成，理由按优先级取最高。 */
    public static FeedScore feedScore(RecommendationInput input,
                                      Set<Long> followeeIds,
                                      Map<Long, Integer> tagWeights,
                                      Map<Long, Integer> boardWeights,
                                      LocalDateTime now) {
        double score = engagement(input.viewCount(), input.likeCount(),
                input.favoriteCount(), input.commentCount())
                * freshness(input.publishedAt(), now);

        boolean following = followeeIds != null && followeeIds.contains(input.authorId());
        if (following) {
            score += FOLLOWING_BOOST;
        }

        int boardWeight = boardWeights == null ? 0 : boardWeights.getOrDefault(input.boardId(), 0);
        score += Math.min(Math.max(boardWeight, 0), WEIGHT_CAP) * BOARD_BOOST_UNIT;

        int maxTagWeight = 0;
        Long bestTagId = null;
        if (tagWeights != null && input.tagIds() != null) {
            for (Long tagId : input.tagIds()) {
                int weight = tagWeights.getOrDefault(tagId, 0);
                if (weight > maxTagWeight
                        || (weight == maxTagWeight && weight > 0
                        && (bestTagId == null || tagId < bestTagId))) {
                    maxTagWeight = weight;
                    bestTagId = tagId;
                }
            }
        }
        score += Math.min(maxTagWeight, WEIGHT_CAP) * TAG_BOOST_UNIT;

        if (input.featured()) {
            score += FEATURED_BOOST;
        }

        RecommendationReasonType reason;
        if (following) {
            reason = RecommendationReasonType.FOLLOWING;
        } else if (maxTagWeight > 0) {
            reason = RecommendationReasonType.INTEREST_TAG;
        } else if (boardWeight > 0) {
            reason = RecommendationReasonType.INTEREST_BOARD;
        } else if (input.featured()) {
            reason = RecommendationReasonType.FEATURED;
        } else {
            reason = RecommendationReasonType.FRESH;
        }
        return new FeedScore(score, reason,
                reason == RecommendationReasonType.INTEREST_TAG ? bestTagId : null);
    }

    /** 相关推荐打分：互动 × 新鲜度 + 共享标签 / 同板块 / 加精加成，理由 SAME_TAG &gt; SAME_BOARD &gt; FRESH。 */
    public static RelatedScore relatedScore(RecommendationInput input,
                                            Set<Long> sourceTagIds,
                                            Long sourceBoardId,
                                            LocalDateTime now) {
        double score = engagement(input.viewCount(), input.likeCount(),
                input.favoriteCount(), input.commentCount())
                * freshness(input.publishedAt(), now);

        int sharedTags = sharedTagCount(input.tagIds(), sourceTagIds);
        score += sharedTags * RELATED_TAG_UNIT;

        boolean sameBoard = sourceBoardId != null && sourceBoardId.equals(input.boardId());
        if (sameBoard) {
            score += RELATED_BOARD_BOOST;
        }
        if (input.featured()) {
            score += RELATED_FEATURED_BOOST;
        }

        RecommendationReasonType reason;
        Long reasonTagId = null;
        if (sharedTags > 0) {
            reason = RecommendationReasonType.SAME_TAG;
            reasonTagId = minSharedTag(input.tagIds(), sourceTagIds);
        } else if (sameBoard) {
            reason = RecommendationReasonType.SAME_BOARD;
        } else {
            reason = RecommendationReasonType.FRESH;
        }
        return new RelatedScore(score, reason, reasonTagId);
    }

    /** 共享标签数按 Set 计数（同一标签只算一次）。 */
    private static int sharedTagCount(Set<Long> candidateTags, Set<Long> sourceTags) {
        if (candidateTags == null || candidateTags.isEmpty()
                || sourceTags == null || sourceTags.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (Long tagId : candidateTags) {
            if (sourceTags.contains(tagId)) {
                count++;
            }
        }
        return count;
    }

    /** 理由标签取共享标签中 ID 最小者（确定性）。 */
    private static Long minSharedTag(Set<Long> candidateTags, Set<Long> sourceTags) {
        Long best = null;
        if (candidateTags == null || sourceTags == null) {
            return null;
        }
        for (Long tagId : candidateTags) {
            if (sourceTags.contains(tagId) && (best == null || tagId < best)) {
                best = tagId;
            }
        }
        return best;
    }
}