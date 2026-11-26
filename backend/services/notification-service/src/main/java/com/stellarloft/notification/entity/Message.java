package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 私信消息（t_message）。
 *
 * <p>纯文本内容（trim 后 1–1000 字）。删除是管理员软删：status 置 DELETED、内容保留供审计，
 * 接口对参与者返回 isDeleted=true 且 content 为空串——因此本表不加逻辑删除列。
 * 未读口径按 is_read 计（不按 status 过滤）：已删除但未读的占位消息仍计入，打开会话即清零。
 */
@Getter
@Setter
@TableName("t_message")
public class Message {

    /** 正常消息 */
    public static final String STATUS_NORMAL = "NORMAL";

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

    /** NORMAL / DELETED（管理员删除） */
    private String status;

    /** 发送时间 */
    private LocalDateTime createdAt;
}