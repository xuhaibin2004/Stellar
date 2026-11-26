package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 推荐候选行（跨表投影：t_post + t_user + t_board）。
 *
 * <p>用普通类 + Lombok 接 MyBatis 结果（不用 record：多字段自动映射不可靠）。
 * 作者已注销时 authorId 及作者字段为 null（LEFT JOIN 的 deleted=0 放在 ON 里）。
 */
@Getter
@Setter
public class RecommendationPostRow {
    private Long id;
    private Long authorId;
    private String authorUsername;
    private String authorNickname;
    private String authorAvatarUrl;
    private String authorRole;
    private Long boardId;
    private String boardSlug;
    private String boardName;
    private String title;
    private String summary;
    private Integer viewCount;
    private Integer likeCount;
    private Integer favoriteCount;
    private Integer commentCount;
    private Integer isPinned;
    private Integer isFeatured;
    private Integer isLocked;
    private LocalDateTime publishedAt;
    private LocalDateTime createdAt;
}