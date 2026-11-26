package com.stellarloft.content.converter;

import com.stellarloft.content.entity.PostFavorite;

import java.time.LocalDateTime;

/** PostFavorite 的 Entity 装配。 */
public final class PostFavoriteConverter {

    private PostFavoriteConverter() {
    }

    public static PostFavorite toEntity(Long postId, Long userId, LocalDateTime now) {
        PostFavorite row = new PostFavorite();
        row.setPostId(postId);
        row.setUserId(userId);
        row.setCreatedAt(now);
        return row;
    }
}
