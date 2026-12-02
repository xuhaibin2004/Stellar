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
 * 本表无逻辑删除：会话不删除；按侧可见性走 a_hidden/b_hidden 与清屏水位
 * （a/b_cleared_before_id），消息级删除走 t_message 的双侧单向标记与 status。
 * last_message_* 是双方共享口径；某侧单向删除末条后用 a/b_override_last_message_*
 * 做本侧局部覆写（0 = 该侧无可见消息），新消息到达时复位回共享口径。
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

    /** A 侧隐藏会话：0 否 / 1 是（单向；对方发新消息或本人再次发送时自动归 0） */
    private Integer aHidden;

    /** B 侧隐藏会话：0 否 / 1 是（单向；对方发新消息或本人再次发送时自动归 0） */
    private Integer bHidden;

    /** A 侧清屏水位（<= 该 ID 的消息对 A 不可见；只进不退，新消息不回退） */
    private Long aClearedBeforeId;

    /** B 侧清屏水位（<= 该 ID 的消息对 B 不可见；只进不退，新消息不回退） */
    private Long bClearedBeforeId;

    /** 最后一条共享消息的发送者 ID */
    private Long lastMessageSenderId;

    /** 最后一条共享消息状态：NORMAL / RECALLED / DELETED */
    private String lastMessageStatus;

    /** A 侧局部覆写末条消息 ID（0 = A 侧无可见消息；NULL = 未覆写，用共享列） */
    private Long aOverrideLastMessageId;

    /** A 侧局部覆写末条时间（用于列表排序回退） */
    private LocalDateTime aOverrideLastMessageAt;

    /** A 侧局部覆写末条预览 */
    private String aOverrideLastMessagePreview;

    /** B 侧局部覆写末条消息 ID（0 = B 侧无可见消息；NULL = 未覆写，用共享列） */
    private Long bOverrideLastMessageId;

    /** B 侧局部覆写末条时间（用于列表排序回退） */
    private LocalDateTime bOverrideLastMessageAt;

    /** B 侧局部覆写末条预览 */
    private String bOverrideLastMessagePreview;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间（DB ON UPDATE 维护） */
    private LocalDateTime updatedAt;
}