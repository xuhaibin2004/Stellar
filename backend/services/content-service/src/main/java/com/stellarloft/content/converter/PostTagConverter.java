package com.stellarloft.content.converter;

import com.stellarloft.content.entity.PostTag;

import java.time.LocalDateTime;

/** PostTag 的 Entity 装配。 */
public final class PostTagConverter {

    private PostTagConverter() {
    }

    public static PostTag toEntity(Long postId, Long tagId, LocalDateTime now) {
        PostTag row = new PostTag();
        row.setPostId(postId);
        row.setTagId(tagId);
        row.setCreatedAt(now);
        return row;
    }
}
