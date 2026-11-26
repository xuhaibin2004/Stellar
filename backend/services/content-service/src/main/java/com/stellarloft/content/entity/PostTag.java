package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 帖子-标签关联实体（t_post_tag）。
 * 更新帖子标签时全量覆盖：先删后插，同一事务。
 */
@Getter
@Setter
@TableName("t_post_tag")
public class PostTag {

    @TableId
    private Long id;

    /** 帖子 ID */
    private Long postId;

    /** 标签 ID */
    private Long tagId;

    private LocalDateTime createdAt;
}