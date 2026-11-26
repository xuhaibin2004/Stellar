package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 问题-标签关联（t_question_tag）。标签本体复用 t_tag。
 * 编辑问题时全量覆盖（先删后插，同一事务）。
 */
@Getter
@Setter
@TableName("t_question_tag")
public class QuestionTag {

    @TableId
    private Long id;

    private Long questionId;

    private Long tagId;

    private LocalDateTime createdAt;
}