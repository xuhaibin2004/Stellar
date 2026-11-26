package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 帖子收藏（t_post_favorite）。
 *
 * <p>与点赞同理：唯一键幂等，取消收藏是物理删除；created_at 是「我的收藏」的排序依据。
 */
@Getter
@Setter
@TableName("t_post_favorite")
public class PostFavorite {

    @TableId
    private Long id;

    private Long postId;

    private Long userId;

    private LocalDateTime createdAt;
}