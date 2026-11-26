package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 一对一私信会话（t_conversation）。
 *
 * <p>(user_a_id, user_b_id) 按用户 ID 升序归一化，uk_pair 保证两人之间只有一个会话；
 * 未读是两侧各一个计数器（原子 UPDATE 维护），打开会话调「标记已读」清零对应一侧。
 * 本表无逻辑删除：会话不删除，消息删除走 t_message.status。
 */
@Getter
@Setter
@TableName("t_conversation")
public class Conversation {

    @TableId
    private Long id;

    /** 参与者 A（约定为较小的用户 ID） */
    private Long userAId;

    /** 参与者 B（约定为较大的用户 ID） */
    private Long userBId;

    /** 最后一条消息 ID */
    private Long lastMessageId;

    /** 最后消息时间（列表排序） */
    private LocalDateTime lastMessageAt;

    /** 最后消息摘要（60 字以内，删除后置为占位文案） */
    private String lastMessagePreview;

    /** A 侧未读数 */
    private Integer aUnread;

    /** B 侧未读数 */
    private Integer bUnread;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间（DB ON UPDATE 维护） */
    private LocalDateTime updatedAt;
}