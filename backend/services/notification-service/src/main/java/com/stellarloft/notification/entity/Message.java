package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 私信消息（t_message）。
 *
 * <p>纯文本内容（trim 后 1–1000 字）。删除分两类：发送者撤回（status 置 RECALLED，
 * 双向生效，内容对双方置空但原文保留供审计）与管理员软删（status 置 DELETED，
 * 内容保留供审计），接口对参与者返回 content 为空串——因此本表不加逻辑删除列。
 * 另有按侧单向删除标记（deleted_by_sender / deleted_by_receiver）：只影响操作方
 * 自己的视图，绝不改 status 与 content，对方视图与举报取证零影响。
 * 未读口径按 is_read 计（不按 status 过滤）：已删除但未读的占位消息仍计入，打开会话即清零。
 */
@Getter
@Setter
@TableName("t_message")
public class Message {

    /** 正常消息 */
    public static final String STATUS_NORMAL = "NORMAL";

    /** 发送者撤回（双向生效，双方视图 content 置空，原文保留供审计） */
    public static final String STATUS_RECALLED = "RECALLED";

    /** 管理员删除（软删，内容保留供审计） */
    public static final String STATUS_DELETED = "DELETED";

    @TableId
    private Long id;

    /** 会话 ID */
    private Long conversationId;

    /** 发送者 */
    private Long senderId;

    /** 接收者 */
    private Long receiverId;

    /** 纯文本内容（trim 后 1-1000 字） */
    private String content;

    /** 接收者是否已读：0 否 / 1 是 */
    private Integer isRead;

    /** 读取时间 */
    private LocalDateTime readAt;

    /** NORMAL / RECALLED（发送者撤回） / DELETED（管理员删除） */
    private String status;

    /** 发送者撤回时间 */
    private LocalDateTime recalledAt;

    /** 发送者单向删除：0 否 / 1 是（仅影响发送者自己的视图） */
    private Integer deletedBySender;

    /** 接收者单向删除：0 否 / 1 是（仅影响接收者自己的视图） */
    private Integer deletedByReceiver;

    /** 发送时间 */
    private LocalDateTime createdAt;
}