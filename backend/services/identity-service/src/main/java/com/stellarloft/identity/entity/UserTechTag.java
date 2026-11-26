package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户技术栈标签实体（t_user_tech_tag），每人最多 8 个。
 */
@Getter
@Setter
@TableName("t_user_tech_tag")
public class UserTechTag {

    @TableId
    private Long id;

    private Long userId;

    /** 标签文本（应用层保证已去空白、去重） */
    private String tagName;

    /** 展示顺序，从 0 开始 */
    private Integer sortOrder;

    private LocalDateTime createdAt;
}