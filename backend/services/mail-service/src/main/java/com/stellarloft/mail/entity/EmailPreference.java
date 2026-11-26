package com.stellarloft.mail.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 邮件偏好（t_email_preference）。
 *
 * <p>无行 = 总开关关闭、五类默认开启；免打扰默认关闭（与 V9 通知偏好「无行 = 六项全开」刻意不同：
 * 邮件是新增的额外消息，默认 opt-in）。本表没有 deleted 列。
 *
 * <p>开关用 Integer（TINYINT）而不是 Boolean：与既有实体的位字段口径一致，
 * 也避免 MyBatis 在 0/1 与 false/true 之间做隐式转换。
 */
@Getter
@Setter
@TableName("t_email_preference")
public class EmailPreference {

    @TableId
    private Long id;

    private Long userId;

    /** 1 开 / 0 关 */
    private Integer enabled;

    /** 评论与回复：1 开 / 0 关 */
    private Integer commentEnabled;

    /** @提醒：1 开 / 0 关 */
    private Integer mentionEnabled;

    /** 问答（被回答 / 被采纳）：1 开 / 0 关 */
    private Integer qaEnabled;

    /** 关注：1 开 / 0 关 */
    private Integer followEnabled;

    /** 通知摘要：1 开 / 0 关 */
    private Integer digestEnabled;

    /** 邮件免打扰：1 开 / 0 关 */
    private Integer quietEnabled;

    /** 免打扰开始（Asia/Shanghai；分钟精度） */
    private LocalTime quietStart;

    /** 免打扰结束（Asia/Shanghai；分钟精度） */
    private LocalTime quietEnd;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}