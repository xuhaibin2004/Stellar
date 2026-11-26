package com.stellarloft.content.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 评论实体（t_comment）。
 *
 * <p>两级结构：
 * <ul>
 *   <li>顶级评论：rootId = null 且 parentId = null</li>
 *   <li>回复：rootId 指向所属顶级评论，parentId 指向被直接回复的评论（可能是顶级也可能是回复）</li>
 * </ul>
 * 因此「回复的回复」不会再产生第三层展示，全部平铺在同一个 rootId 下。
 */
@Getter
@Setter
@TableName("t_comment")
public class Comment {

    @TableId
    private Long id;

    /** 所属帖子 ID */
    private Long postId;

    /** 评论作者 ID */
    private Long authorId;

    /** 所属顶级评论 ID；顶级评论为 null */
    private Long rootId;

    /** 直接回复的评论 ID；顶级评论为 null */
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