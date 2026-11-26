package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 通知摘要单行调度状态（t_notification_digest_schedule）。 */
@Getter
@Setter
@TableName("t_notification_digest_schedule")
public class NotificationDigestSchedule {

    @TableId
    private Long id;

    private LocalDateTime period;

    private Long lastUserId;

    private String status;

    private String leaseOwner;

    private LocalDateTime leaseUntil;

    private LocalDateTime updatedAt;
}
