package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 问题实体（t_question）。
 *
 * <p>问答是独立内容类型，不复用 t_post：两者的状态机、计数与页面语义都不同
 * （帖子有草稿，问题提问即发布）。板块与标签复用 content 模块的 t_board / t_tag。
 *
 * <p>公开查询必须显式带 status='PUBLISHED'（逻辑删除只保证 deleted=0）；
 * accepted_answer_id 非空即「已解决」，与 t_answer.is_accepted 同事务维护。
 */
@Getter
@Setter
@TableName("t_question")
public class Question {

    public static final String STATUS_PUBLISHED = "PUBLISHED";

    /** 审核域轮次新增：先审后发命中时落此状态，通过审核后转 PUBLISHED */
    public static final String STATUS_PENDING = "PENDING";

    /** 审核域轮次新增：审核未通过，提问者编辑后重新判定 */
    public static final String STATUS_REJECTED = "REJECTED";

    /** 治理域轮次启用：HIDDEN 对所有非管理员 404（含作者），仅后台列表可见 */
    public static final String STATUS_HIDDEN = "HIDDEN";

    @TableId
    private Long id;

    /** 提问者用户 ID */
    private Long authorId;

    /** 所属板块 ID */
    private Long boardId;

    /** 标题，5-120 字符 */
    private String title;

    /** 列表摘要，服务端从 Markdown 生成 */
    private String summary;

    /** Markdown 原文（不存 HTML） */
    private String contentMd;

    /** 状态：PENDING / PUBLISHED / REJECTED / HIDDEN（HIDDEN 仅治理处置） */
    private String status;

    /** 采纳的回答 ID；非空即已解决 */
    private Long acceptedAnswerId;

    /** 置顶：1 时列表排序首位（治理域轮次新增） */
    private Integer isPinned;

    /** 加精（治理域轮次新增） */
    private Integer isFeatured;

    /** 锁定：1 时禁止新回答，已有回答保留（治理域轮次新增） */
    private Integer isLocked;

    /** 审核未通过原因（作者可见）；通过 / 重新提交时清空（审核域轮次新增） */
    private String reviewNote;

    /** 最近一次审核时间（审核域轮次新增） */
    private LocalDateTime reviewedAt;

    /** 可见回答数（PUBLISHED 且未删除）：写回答 +1 / 隐藏或公开态删除 -1 */
    private Integer answerCount;

    /** 评论数（含回复；第二十一轮新增） */
    private Integer commentCount;

    /** 浏览数（按「问题 + 查看者 + 自然日」去重） */
    private Integer viewCount;

    /** 热度分（冗余）：浏览 1 / 回答 20 / 采纳 50，无时间衰减 */
    private Integer hotScore;

    /** 发布后每次编辑更新（从未编辑为 null） */
    private LocalDateTime lastEditedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 逻辑删除：0 否 / 1 是 */
    @TableLogic
    private Integer deleted;
}