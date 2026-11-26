package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 通知摘要头（t_notification_digest）。 */
@Getter
@Setter
@TableName("t_notification_digest")
public class NotificationDigest {

    @TableId
    private Long id;

    private Long userId;

    /** DAILY / WEEKLY（生成时的快照） */
    private String frequency;

    private LocalDateTime periodStart;

    private LocalDateTime periodEnd;

    private Integer notificationCount;

    private Integer actorCount;

    private Integer groupCount;

    private LocalDateTime createdAt;
}