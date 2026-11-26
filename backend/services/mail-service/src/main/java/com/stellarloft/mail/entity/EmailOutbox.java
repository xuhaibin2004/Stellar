package com.stellarloft.mail.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 邮件 outbox（t_email_outbox）：一行一封待投递 / 已投递邮件。
 *
 * <p>to_email / subject / body_text / body_html 是 PII：投递需要明文，
 * 因此靠 30 天保留期 + 日志脱敏 + .gitignore 控制扩散面，不要在日志里打印这些列。
 */
@Getter
@Setter
@TableName("t_email_outbox")
public class EmailOutbox {

    @TableId
    private Long id;

    private Long userId;

    /** 收件邮箱快照（PII） */
    private String toEmail;

    /** MailCategory.name() */
    private String category;

    /** 1 = 事务性账号邮件（投递前跳过邮件偏好复查）；null / 0 = 通知邮件 */
    private Integer transactional;

    private String templateCode;

    private String subject;

    private String bodyText;

    private String bodyHtml;

    /** 退订链接；SECURITY / TEST 为 null */
    private String unsubscribeUrl;

    /** RFC 8058 一键退订端点 URL（SECURITY / TEST 为 NULL，第二十四轮新增） */
    private String oneClickUrl;

    /** MailStatus.* */
    private String status;

    /** 当前投递 worker 的独占认领令牌 */
    private String claimToken;

    /** 当前认领租约截止；过期 worker 不得再更新终态 */
    private LocalDateTime leaseUntil;

    /** SMTP 已开始接受投递的时间；用于区分可重试与结果未知 */
    private LocalDateTime deliveryStartedAt;

    private Integer attempts;

    private LocalDateTime nextAttemptAt;

    /** 免打扰延迟投递截止；NULL 表示未因静默时段延期 */
    private LocalDateTime deferredUntil;

    private String lastError;

    /** 硬退信分类：PERMANENT；NULL = 瞬时失败或未失败（第二十四轮新增） */
    private String failureClass;

    private String dedupeKey;

    /** 来源站内通知 ID（测试邮件为 null） */
    private Long notificationId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime sentAt;
}
