package com.stellarloft.governance.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 举报工单（t_report）。
 *
 * <p>没有 {@code @TableLogic}：举报是治理凭证，只改状态不删除，也不提供删除接口。
 * target_title / target_author_id / context_id 是提交时快照，目标被删后仍可回溯。
 */
@Getter
@Setter
@TableName("t_report")
public class Report {

    @TableId
    private Long id;

    /** 举报人 */
    private Long reporterId;

    /** POST / COMMENT / QUESTION / ANSWER / USER */
    private String targetType;

    private Long targetId;

    /** 跳转父内容：评论→帖子 ID；回答→问题 ID；其余 null */
    private Long contextId;

    /** 目标作者 / 被举报用户（快照） */
    private Long targetAuthorId;

    /** 目标摘要快照（标题 / 前 80 字 / 昵称），≤200 */
    private String targetTitle;

    /** SPAM / ADVERTISEMENT / ABUSE / PORNOGRAPHY / ILLEGAL / OTHER */
    private String reason;

    /** 补充说明，≤500；trim 后为空存 null */
    private String description;

    /** PENDING / ACCEPTED / REJECTED */
    private String status;

    private Long handledBy;

    private LocalDateTime handledAt;

    private String handleNote;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}