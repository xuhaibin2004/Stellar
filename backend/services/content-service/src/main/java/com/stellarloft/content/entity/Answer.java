package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 回答实体（t_answer）。
 *
 * <p>同一用户可以在同一问题下多次回答（不做唯一键）；采纳唯一性由应用在事务内
 * 同时更新 t_question.accepted_answer_id 与相关行的 is_accepted 保证
 * （MySQL 没有部分唯一索引，UNIQUE(question_id, is_accepted) 会让多条 0 互相冲突）。
 */
@Getter
@Setter
@TableName("t_answer")
public class Answer {

    public static final String STATUS_PUBLISHED = "PUBLISHED";

    /** 审核域轮次新增：先审后发命中时落此状态，通过审核后转 PUBLISHED */
    public static final String STATUS_PENDING = "PENDING";

    /** 审核域轮次新增：审核未通过，回答者编辑后重新判定 */
    public static final String STATUS_REJECTED = "REJECTED";

    /** 治理轮次启用：HIDDEN 对所有非管理员 404（含作者），仅后台列表可见 */
    public static final String STATUS_HIDDEN = "HIDDEN";

    @TableId
    private Long id;

    /** 所属问题 ID */
    private Long questionId;

    /** 回答者用户 ID */
    private Long authorId;

    /** Markdown 原文（不存 HTML） */
    private String contentMd;

    /** 状态：PENDING / PUBLISHED / REJECTED / HIDDEN（HIDDEN 仅治理处置） */
    private String status;

    /** 是否被采纳：0 否 / 1 是 */
    private Integer isAccepted;

    /** 赞同数（第十七轮新增） */
    private Integer upvoteCount;

    /** 反对数（第十七轮新增） */
    private Integer downvoteCount;

    /** 评论数（含回复；第十八轮新增） */
    private Integer commentCount;

    /** 审核未通过原因（作者可见）；通过 / 重新提交时清空（审核域轮次新增） */
    private String reviewNote;

    /** 最近一次审核时间（审核域轮次新增） */
    private LocalDateTime reviewedAt;

    /** 发布后每次编辑更新 */
    private LocalDateTime lastEditedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 逻辑删除：0 否 / 1 是 */
    @TableLogic
    private Integer deleted;
}