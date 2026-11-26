package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 问题评论投票：对应 {@code t_question_comment_vote}。
 *
 * <p>镜像 {@code t_answer_comment_vote}：物理删除、无逻辑删除列；{@code value} 仅取 1（赞同）或 -1（反对），
 * 同人同评论唯一，切换直接同行 UPDATE {@code value}。
 */
@Getter
@Setter
@TableName("t_question_comment_vote")
public class QuestionCommentVote {

    @TableId
    private Long id;

    private Long questionCommentId;

    private Long userId;

    /** MySQL 关键字 {@code value} 显式声明列名 */
    @TableField("value")
    private Integer value;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}