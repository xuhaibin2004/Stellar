package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.stellarloft.content.vo.PostStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import com.stellarloft.content.service.PostViewService;

/**
 * 帖子实体（t_post）。
 * content_md 只存 Markdown 原文；所有公开查询必须显式带 status=PUBLISHED
 * （逻辑删除只保证 deleted=0，不区分草稿）。
 */
@Getter
@Setter
@TableName("t_post")
public class Post {

    public static final String STATUS_DRAFT = PostStatus.DRAFT;
    public static final String STATUS_PUBLISHED = PostStatus.PUBLISHED;

    /** 审核域轮次新增：先审后发命中时落此状态，通过审核后转 PUBLISHED */
    public static final String STATUS_PENDING = PostStatus.PENDING;

    /** 审核域轮次新增：审核未通过，作者编辑后重新判定 */
    public static final String STATUS_REJECTED = PostStatus.REJECTED;

    /** 治理域轮次启用：HIDDEN 对所有非管理员 404（含作者），仅后台列表可见 */
    public static final String STATUS_HIDDEN = PostStatus.HIDDEN;

    /** 仅保留语义：删除由逻辑删除（deleted=1）覆盖，该状态不落库 */
    public static final String STATUS_DELETED = PostStatus.DELETED;

    @TableId
    private Long id;

    /** 作者用户 ID */
    private Long authorId;

    /** 所属板块 ID */
    private Long boardId;

    /** 标题；草稿可为空 */
    private String title;

    /** 列表摘要，服务端从 Markdown 生成 */
    private String summary;

    /** Markdown 原文（不存 HTML） */
    private String contentMd;

    /** 状态：DRAFT / PENDING / REJECTED / PUBLISHED（HIDDEN / DELETED 仅保留语义） */
    private String status;

    /** 浏览数（同日同查看者只 +1，由 PostViewService 去重） */
    private Integer viewCount;

    /** 评论数（含回复；顶级评论级联删除时按 1+回复数 扣减） */
    private Integer commentCount;

    /** 点赞数（首次点赞 +1 / 取消 -1） */
    private Integer likeCount;

    /** 收藏数（首次收藏 +1 / 取消 -1） */
    private Integer favoriteCount;

    /**
     * 热度分（冗余）：浏览 1 / 点赞 5 / 收藏 10 / 评论 15，无时间衰减。
     * 与三个计数在同一原子 UPDATE 内维护，hot 排序只读本列。
     */
    private Integer hotScore;

    /** 置顶（治理域轮次启用操作入口，列表排序首位） */
    private Integer isPinned;

    /** 加精（治理域轮次启用操作入口） */
    private Integer isFeatured;

    /** 锁定：1 时禁止新评论，已有评论保留（治理域轮次新增） */
    private Integer isLocked;

    /** 审核未通过原因（作者可见）；通过 / 转草稿时清空（审核域轮次新增） */
    private String reviewNote;

    /** 最近一次审核时间（审核域轮次新增） */
    private LocalDateTime reviewedAt;

    /** 首次发布时间（发布后不再变化；PENDING 期间为 NULL） */
    private LocalDateTime publishedAt;

    /** 发布后每次内容修改更新 */
    private LocalDateTime lastEditedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 逻辑删除：0 否 / 1 是 */
    @TableLogic
    private Integer deleted;
}
