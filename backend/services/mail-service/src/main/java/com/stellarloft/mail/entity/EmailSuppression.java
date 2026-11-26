package com.stellarloft.mail.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 邮件投递抑制列表（t_email_suppression）：按邮箱地址的投递抑制。
 *
 * <p>唯一键 uk_email 幂等（每地址至多一行）；reason = BOUNCE_PERMANENT。
 * 物理行、无 deleted 列、无保留期 —— 硬退信事实本身就是长期治理记录（镜像 {@link EmailOutbox}）。
 */
@Getter
@Setter
@TableName("t_email_suppression")
public class EmailSuppression {

    @TableId
    private Long id;

    /** 抑制邮箱（归一化小写，PII：不进日志） */
    private String email;

    /** 退信时的收件用户 ID；地址无主时为 null */
    private Long userId;

    /** 抑制原因：BOUNCE_PERMANENT */
    private String reason;

    /** 触发抑制的 outbox 行 ID（溯源） */
    private Long outboxId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}