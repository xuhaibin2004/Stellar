package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;

/**
 * 账号安全一次性令牌（t_account_token）。
 *
 * <p>三张邮件表与本表都没有 deleted 列：令牌靠 used_at 表达「已用 / 已失效」，
 * 自定义 SQL 不要写 deleted = 0。
 */
@Getter
@Setter
@TableName("t_account_token")
public class AccountToken {

    @TableId
    private Long id;

    private Long userId;

    /** AccountTokenPurpose.name() */
    private String purpose;

    /** SHA-256(明文 token) 十六进制；明文永不落库、永不进日志 */
    private String tokenHash;

    /**
     * VERIFY_EMAIL：签发时的当前邮箱（确认时用它判断邮箱是否已变）；
     * CHANGE_EMAIL：新邮箱；RESET_PASSWORD：null。
     */
    private String newEmail;

    private LocalDateTime expiresAt;

    /** 使用或失效时间；null = 仍可用 */
    private LocalDateTime usedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
