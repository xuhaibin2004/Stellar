package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 通知偏好（t_notification_preference）。
 *
 * <p>无行 = 六项全开；关闭是 0，行保留，没有删除语义，因此本表<b>没有 deleted 列</b>
 * （全局 logic-delete-field 在实体无该字段时不会追加条件）。
 * 六个开关只影响「之后新产生的通知」，不删除 / 不回填历史通知。
 */
@Getter
@Setter
@TableName("t_notification_preference")
public class NotificationPreference {

    @TableId
    private Long id;

    private Long userId;

    /** @提醒：1 开 / 0 关 */
    private Integer mentionEnabled;

    /** 评论与回复：1 开 / 0 关 */
    private Integer commentEnabled;

    /** 点赞与收藏：1 开 / 0 关 */
    private Integer interactionEnabled;

    /** 关注：1 开 / 0 关 */
    private Integer followEnabled;

    /** 问答（被回答 / 被采纳）：1 开 / 0 关 */
    private Integer qaEnabled;

    /** 徽章：1 开 / 0 关 */
    private Integer badgeEnabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}