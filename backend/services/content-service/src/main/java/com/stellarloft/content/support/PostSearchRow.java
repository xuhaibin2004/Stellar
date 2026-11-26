package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 帖子搜索结果行（MyBatis 投影）。
 *
 * <p>刻意用 Lombok 普通类而不是 record：MyBatis 对多字段 record 的构造器自动映射不可靠。
 * 字段名与 SQL 别名按 {@code map-underscore-to-camel-case} 自动映射。
 */
@Getter
@Setter
public class PostSearchRow {
    private Long id;
    private String title;
    private String contentExcerpt;
    private LocalDateTime publishedAt;
    private Long boardId;
    private String boardName;
    private Long authorId;
    private String authorUsername;
    private String authorNickname;
    private String authorAvatarUrl;
    private String authorRole;
    private Integer viewCount;
    private Integer likeCount;
    private Integer commentCount;
}