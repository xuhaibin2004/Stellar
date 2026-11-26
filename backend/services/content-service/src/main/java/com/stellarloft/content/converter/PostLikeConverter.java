package com.stellarloft.content.converter;

import com.stellarloft.content.entity.PostLike;

import java.time.LocalDateTime;

/** PostLike 的 Entity 装配。 */
public final class PostLikeConverter {

    private PostLikeConverter() {
    }

    public static PostLike toEntity(Long postId, Long userId, LocalDateTime now) {
        PostLike row = new PostLike();
        row.setPostId(postId);
        row.setUserId(userId);
        row.setCreatedAt(now);
        return row;
    }
}
