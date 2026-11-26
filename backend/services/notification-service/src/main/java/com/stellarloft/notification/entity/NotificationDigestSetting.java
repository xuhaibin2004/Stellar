package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 通知摘要设置（t_notification_digest_setting）。
 *
 * <p>无行 = 未开启（与 V9 通知偏好「无行 = 全开」刻意相反）。
 * 本表没有 deleted 列：关闭是 enabled=0，行保留。
 */
@Getter
@Setter
@TableName("t_notification_digest_setting")
public class NotificationDigestSetting {

    @TableId
    private Long id;

    private Long userId;

    /** 1 开 / 0 关 */
    private Integer enabled;

    /** DAILY / WEEKLY */
    private String frequency;

    /** 0-23，Asia/Shanghai */
    private Integer deliveryHour;

    /** 1 周一 … 7 周日；仅 WEEKLY 使用 */
    private Integer deliveryDayOfWeek;

    /** 最近一次调度生成时间；手动生成不更新 */
    private LocalDateTime lastGeneratedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}