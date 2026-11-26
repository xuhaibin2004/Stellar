package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 帖子点赞（t_post_like）。
 *
 * <p>唯一键 (post_id, user_id) 保证幂等；取消点赞是物理删除，便于再次点赞。
 * 不加逻辑删除列是刻意的：点赞记录没有审计价值，保留会让唯一键冲突语义变复杂。
 */
@Getter
@Setter
@TableName("t_post_like")
public class PostLike {

    @TableId
    private Long id;

    private Long postId;

    private Long userId;

    private LocalDateTime createdAt;
}