package com.stellarloft.content.converter;

import com.stellarloft.content.entity.PostViewDaily;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** PostViewDaily 的 Entity 装配。 */
public final class PostViewDailyConverter {

    private PostViewDailyConverter() {
    }

    public static PostViewDaily toEntity(Long postId, String viewerKey, LocalDate viewDate, LocalDateTime now) {
        PostViewDaily row = new PostViewDaily();
        row.setPostId(postId);
        row.setViewerKey(viewerKey);
        row.setViewDate(viewDate);
        row.setCreatedAt(now);
        return row;
    }
}
