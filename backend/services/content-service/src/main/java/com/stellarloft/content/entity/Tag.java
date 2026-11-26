package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 标签实体（t_tag）。
 * 发帖时自由输入自动创建；name 在 utf8mb4_0900_ai_ci 排序规则下大小写不敏感唯一；
 * 孤立标签（post_count=0）保留，不做清理。
 */
@Getter
@Setter
@TableName("t_tag")
public class Tag {

    @TableId
    private Long id;

    /** 标签名 */
    private String name;

    /** 关联已发布帖子数（发布 +1 / 删除 -1） */
    private Integer postCount;

    /** 关联已发布问题数（提问 +1 / 删除问题 -1） */
    private Integer questionCount;

    private LocalDateTime createdAt;
}