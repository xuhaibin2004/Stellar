package com.stellarloft.governance.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 站内公告实体（t_announcement）。
 * 正文只存 Markdown 原文（渲染与消毒在前端）；summary 由服务端从 Markdown 生成。
 * 状态机 DRAFT → PUBLISHED → ARCHIVED → PUBLISHED；公告不过敏感词（管理员内容）。
 */
@Getter
@Setter
@TableName("t_announcement")
public class Announcement {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    public static final String STATUS_ARCHIVED = "ARCHIVED";

    public static final String LEVEL_NORMAL = "NORMAL";
    public static final String LEVEL_IMPORTANT = "IMPORTANT";

    @TableId
    private Long id;

    /** 标题（trim 后 2-120） */
    private String title;

    /** 列表摘要，服务端从 Markdown 生成（列表/横幅不读正文大字段） */
    private String summary;

    /** Markdown 原文（不存 HTML） */
    private String contentMd;

    /** NORMAL / IMPORTANT（前台横幅强调） */
    private String level;

    /** DRAFT / PUBLISHED / ARCHIVED */
    private String status;

    /** 1 时优先展示（横幅与列表首位） */
    private Integer isPinned;

    /** 发布时间；草稿为 NULL，归档保留原值，重新发布刷新 */
    private LocalDateTime publishedAt;

    /** 创建人（ADMIN）用户 ID */
    private Long createdBy;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 逻辑删除：0 否 / 1 是 */
    @TableLogic
    private Integer deleted;
}