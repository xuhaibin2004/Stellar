package com.stellarloft.mail.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 邮件退订 token（t_email_unsubscribe_token）：一次性，GET 只展示、POST 才 markUsed。
 *
 * <p>token 自证身份：公开接口不暴露 userId / 邮箱明文，只有 token 本身。
 */
@Getter
@Setter
@TableName("t_email_unsubscribe_token")
public class EmailUnsubscribeToken {

    @TableId
    private Long id;

    private String token;

    private Long userId;

    /** MailCategory.name()：COMMENT / MENTION / QA / FOLLOW / DIGEST */
    private String category;

    private LocalDateTime expiresAt;

    /** 使用时间；非空即已失效 */
    private LocalDateTime usedAt;

    private LocalDateTime createdAt;
}
