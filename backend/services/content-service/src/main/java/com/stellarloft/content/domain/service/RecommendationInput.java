package com.stellarloft.content.domain.service;

import java.time.LocalDateTime;
import java.util.Set;

/** 推荐打分的纯输入：不依赖 DTO / 实体，便于单测。 */
public record RecommendationInput(
        Long authorId,
        Long boardId,
        Set<Long> tagIds,
        int viewCount,
        int likeCount,
        int favoriteCount,
        int commentCount,
        boolean featured,
        LocalDateTime publishedAt) {
}