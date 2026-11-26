package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 问题评论实体（t_question_comment）。
 *
 * <p>镜像 {@link com.stellarloft.content.entity.AnswerComment}：两级评论，回复的回复也归并到
 * 顶级评论（root_id 指向顶级评论），展示层永远只有两层。独立建表而不复用 t_comment / t_answer_comment，
 * 是因为两个既有评论表分别以 post_id / answer_id NOT NULL 绑定宿主，
 * 硬塞 question_id 会给既有链路加判别列。
 */
@Getter
@Setter
@TableName("t_question_comment")
public class QuestionComment {

    @TableId
    private Long id;

    /** 所属问题 ID */
    private Long questionId;

    /** 评论作者 ID */
    private Long authorId;

    /** 所属顶级评论 ID；顶级评论为 null */
    private Long rootId;

    /** 直接回复的评论 ID（顶级或回复）；顶级评论为 null */
    private Long parentId;

    /** 被回复评论的作者 ID（冗余，用于展示「回复 @昵称」） */
    private Long replyToUserId;

    /** 纯文本内容，不做 Markdown / HTML 解析 */
    private String content;

    /** 赞同数（第二十三轮新增） */
    private Integer upvoteCount;

    /** 反对数（第二十三轮新增） */
    private Integer downvoteCount;

    private LocalDateTime createdAt;

    /** 无编辑功能，字段预留 */
    private LocalDateTime updatedAt;

    /** 逻辑删除：0 否 / 1 是 */
    @TableLogic
    private Integer deleted;
}